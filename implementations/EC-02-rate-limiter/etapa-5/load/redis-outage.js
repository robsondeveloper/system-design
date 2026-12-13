// Experimento 6: o Redis cai no meio do tráfego. Rodado pelo redis-outage.sh, que derruba e
// devolve o Redis no meio da carga; sozinho, é só tráfego constante nas três rotas.
//
// Tráfego (padrão 300 req/s): login 30/s, criar link 30/s, ler link 240/s, cada requisição de
// um entre 100 mil usuários sorteados, longe dos limites. Nenhum 429 é esperado: o que se mede é
// o que acontece quando o limiter não consegue decidir.
//
// Cada resposta é classificada pelo que o gateway disse, e não pelo relógio (o k6 não sabe
// quando o Redis caiu):
//   normal     tem X-RateLimit-Remaining e não tem X-RateLimit-Degraded: o limiter decidiu com o
//              Redis respondendo;
//   degradada  o resto: fail-open, fail-closed (503), na Etapa 3 o 500 do Redis fora e, na Etapa 5,
//              a leitura decidida pelo balde local com o shard fora (X-RateLimit-Degraded: local).
// Na Etapa 5, só os clientes do shard derrubado (~1/3) degradam.
// No fim, latência e status de cada rota nos dois estados, e o primeiro e o último instante
// degradado (para comparar com os instantes que o redis-outage.sh imprime).
import { Counter, Trend } from 'k6/metrics';
import { GATEWAY_URL, UPSTREAM_URL, createLink, login, readLink, seedLink, waitFor } from './lib/gateway.js';

const DURATION = __ENV.DURATION || '60s';
const USERS = Number(__ENV.USERS || 100000);
const RATES = { login: Number(__ENV.RATE_LOGIN || 30), create: Number(__ENV.RATE_CREATE || 30), read: Number(__ENV.RATE_READ || 240) };
const ROUTES = ['login', 'create', 'read'];
const STATES = ['normal', 'degraded'];
const STATUSES = [0, 200, 201, 404, 429, 500, 502, 503];

const latency = new Trend('outage_latency', true);
const responses = new Counter('outage_responses');
const degradedAt = new Trend('outage_degraded_at');

const thresholds = {};
// Sub-métricas só aparecem no resumo se tiverem threshold: estes são triviais, só para isso.
for (const route of ROUTES) {
  for (const state of STATES) thresholds[`outage_latency{route:${route},state:${state}}`] = ['max>=0'];
  for (const status of STATUSES) thresholds[`outage_responses{route:${route},status:${status}}`] = ['count>=0'];
}

const scenario = (route) => ({
  executor: 'constant-arrival-rate', rate: RATES[route], timeUnit: '1s', duration: DURATION,
  // Na Etapa 3, cada requisição esperava 2 s com o Redis fora: 300/s × 2 s = 600 em voo.
  preAllocatedVUs: 50, maxVUs: 2000, env: { ROUTE: route }, exec: 'hit',
});

export const options = {
  scenarios: { login: scenario('login'), create: scenario('create'), read: scenario('read') },
  thresholds,
  summaryTrendStats: ['min', 'p(50)', 'p(99)', 'max', 'count'],
};

export function setup() {
  waitFor(GATEWAY_URL);
  waitFor(UPSTREAM_URL);
  return { code: seedLink() };
}

export function hit(data) {
  const route = __ENV.ROUTE;
  const user = `user-${Math.floor(Math.random() * USERS)}`;
  const res = route === 'login' ? login(user) : route === 'create' ? createLink(user) : readLink(user, data.code);
  // Etapa 5: a leitura com o shard fora tem X-RateLimit-Remaining (o balde local decidiu), mas
  // vem marcada com X-RateLimit-Degraded: local. Também conta como degradada.
  const decided = res.headers['X-Ratelimit-Remaining'] !== undefined && res.headers['X-Ratelimit-Degraded'] === undefined;
  const state = decided ? 'normal' : 'degraded';
  latency.add(res.timings.duration, { route, state });
  responses.add(1, { route, status: String(res.status) });
  if (state === 'degraded') degradedAt.add(Date.now());
}

export function handleSummary(data) {
  const m = data.metrics;
  const fmt = (v) => (v === undefined ? '—' : v < 10 ? v.toFixed(2) : v.toFixed(0));
  let out = `\n  ${'rota'.padEnd(8)} ${'estado'.padEnd(10)} ${'n'.padStart(6)}  ${'p50 ms'.padStart(8)} ${'p99 ms'.padStart(8)} ${'max ms'.padStart(8)}\n`;
  for (const route of ROUTES) {
    for (const state of STATES) {
      const v = (m[`outage_latency{route:${route},state:${state}}`] || {}).values || {};
      out += `  ${route.padEnd(8)} ${state.padEnd(10)} ${String(v.count || 0).padStart(6)}  ${fmt(v['p(50)']).padStart(8)} ${fmt(v['p(99)']).padStart(8)} ${fmt(v.max).padStart(8)}\n`;
    }
  }
  out += '\n  status por rota:\n';
  for (const route of ROUTES) {
    const parts = STATUSES.map((s) => [s, ((m[`outage_responses{route:${route},status:${s}}`] || {}).values || {}).count || 0])
      .filter(([, c]) => c > 0).map(([s, c]) => `${s}×${c}`);
    out += `    ${route.padEnd(8)} ${parts.join('  ')}\n`;
  }
  const d = (m.outage_degraded_at || {}).values;
  if (d && d.count) {
    out += `\n  respostas degradadas: ${d.count}, da primeira (${Math.round(d.min)}) à última (${Math.round(d.max)}): ${((d.max - d.min) / 1000).toFixed(2)} s\n`;
  } else {
    out += '\n  nenhuma resposta degradada\n';
  }
  return { stdout: out + '\n' };
}
