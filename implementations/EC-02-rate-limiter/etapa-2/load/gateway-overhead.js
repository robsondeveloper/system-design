// Linha de base para o Experimento 7 (Etapa 4): quanto o gateway acrescenta de latência.
//
//   docker compose up -d
//   docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
//
// Mesma requisição (GET de um link que existe), à mesma taxa, em duas fases medidas:
// direto no upstream e pelo gateway. Antes, um aquecimento descartado bate nos dois, para o
// JIT das duas JVMs esquentar. Sem ele, a comparação mediria o JIT, não o gateway.
//
// Pelo gateway, cada requisição vem de um entre 100 mil usuários sorteados: ~1 requisição por
// usuário por minuto a 2.000/s, longe do limite. O que se mede é o custo de passar pelo
// limiter e pelo proxy, não o 429. Os 100 mil clientes também enchem o mapa do limiter.
import http from 'k6/http';
import { check } from 'k6';
import { GATEWAY_URL, UPSTREAM_URL, readCounter, waitFor } from './lib/gateway.js';

const RATE = Number(__ENV.RATE || 2000);
const WARMUP = __ENV.WARMUP || '30s';
const DURATION = __ENV.DURATION || '60s';
const USERS = Number(__ENV.USERS || 100000);

const seconds = (d) => Number(d.replace('s', ''));

const scenario = (target, startTime, duration) => ({
  executor: 'constant-arrival-rate',
  rate: RATE,
  timeUnit: '1s',
  duration,
  startTime,
  preAllocatedVUs: 50,
  maxVUs: 500,
  env: { TARGET: target },
});

export const options = {
  scenarios: {
    warmup_direct: scenario('direct', '0s', WARMUP),
    warmup_gateway: scenario('gateway', '0s', WARMUP),
    direct: scenario('direct', WARMUP, DURATION),
    gateway: scenario('gateway', `${seconds(WARMUP) + seconds(DURATION)}s`, DURATION),
  },
  summaryTrendStats: ['p(50)', 'p(95)', 'p(99)', 'max'],
  // Os thresholds só existem para o resumo mostrar uma linha por fase medida.
  thresholds: {
    'http_req_duration{scenario:direct}': ['p(99)<1000'],
    'http_req_duration{scenario:gateway}': ['p(99)<1000'],
    'http_req_failed{scenario:gateway}': ['rate<0.01'],
  },
};

export function setup() {
  waitFor(GATEWAY_URL);
  waitFor(UPSTREAM_URL);
  const res = http.post(`${UPSTREAM_URL}/api/links`, JSON.stringify({ url: 'https://example.com' }), {
    headers: { 'Content-Type': 'application/json' },
  });
  return { code: res.json('code'), rejectedBefore: readCounter(GATEWAY_URL, 'ratelimit_decisions_total', 'decision="rejected"') };
}

export default function (data) {
  const direct = __ENV.TARGET === 'direct';
  const res = direct
    ? http.get(`${UPSTREAM_URL}/api/links/${data.code}`, { tags: { name: 'GET /api/links/{code}' } })
    : http.get(`${GATEWAY_URL}/api/links/${data.code}`, {
        headers: { 'X-User-Id': `user-${Math.floor(Math.random() * USERS)}` },
        tags: { name: 'GET /api/links/{code}' },
      });
  check(res, { '200': (r) => r.status === 200 });
}

export function teardown(data) {
  const rejected = readCounter(GATEWAY_URL, 'ratelimit_decisions_total', 'decision="rejected"') - data.rejectedBefore;
  const tracked = readCounter(GATEWAY_URL, 'ratelimit_clients_tracked');
  console.log(`\n  429 durante a carga: ${rejected}; clientes com estado no limiter agora: ${tracked}\n`);
}
