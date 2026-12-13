// Experimento 7 (linha de base para a Etapa 4): quanto o caminho pelo gateway acrescenta de
// latência, e quanto disso é a ida ao Redis.
//
//   STORE=<memory | redis-naive | redis-lua> docker compose up -d
//   docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
//
// Mesma requisição (GET de um link que existe), à mesma taxa, em duas fases medidas: direto no
// upstream e pela entrada do sistema (nginx → gateway → upstream). Antes, um aquecimento
// descartado bate nos dois, para o JIT das JVMs esquentar. Sem ele, a comparação mediria o
// JIT, não o gateway.
//
// Pelo gateway, cada requisição vem de um entre 100 mil usuários sorteados: ~1 requisição por
// usuário por minuto a 2.000/s, longe do limite. O que se mede é o custo de passar pelo
// limiter e pelo proxy, não o 429. Trocando só o STORE, a diferença entre as rodadas é o
// custo do Redis (e do script). No fim, o script mostra também o tempo médio da decisão,
// medido dentro dos gateways (ratelimit_decision_duration_seconds), e as idas ao Redis.
import http from 'k6/http';
import { check } from 'k6';
import { GATEWAY_NODES, GATEWAY_URL, UPSTREAM_URL, algorithm, readCounter, store, waitFor } from './lib/gateway.js';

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
  return { code: res.json('code'), before: nodeTotals() };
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

// Somas de todos os gateways: pelo nginx, cada /metrics cai num diferente.
function nodeTotals() {
  const sum = (name, label) => GATEWAY_NODES.reduce((acc, url) => acc + readCounter(url, name, label), 0);
  return {
    rejected: sum('ratelimit_decisions_total', 'decision="rejected"'),
    decisions: sum('ratelimit_decision_duration_seconds_count'),
    decisionSeconds: sum('ratelimit_decision_duration_seconds_sum'),
    roundTrips: sum('ratelimit_redis_roundtrips_total'),
  };
}

export function teardown(data) {
  const now = nodeTotals();
  const decisions = now.decisions - data.before.decisions;
  const meanUs = ((now.decisionSeconds - data.before.decisionSeconds) / decisions) * 1e6;
  const tracked = GATEWAY_NODES.map((url) => readCounter(url, 'ratelimit_clients_tracked'));
  // Percentis dos últimos ~2 min, por gateway: cobrem a fase medida, não o aquecimento.
  const us = (url, q) => (readCounter(url, 'ratelimit_decision_duration_seconds', `quantile="${q}"`) * 1e6).toFixed(0);
  const quantiles = GATEWAY_NODES.map((url) => `${us(url, '0.5')} / ${us(url, '0.99')}`).join('  |  ');
  const st = store();
  console.log(`\n  ${algorithm()} / ${st}` +
    `\n  429 durante a carga: ${now.rejected - data.before.rejected}` +
    `\n  decisões: ${decisions}, tempo médio da decisão dentro do gateway (com o aquecimento): ${meanUs.toFixed(1)} µs` +
    `\n  decisão p50 / p99 por gateway, fase medida: ${quantiles} µs` +
    `\n  idas ao Redis por decisão: ${((now.roundTrips - data.before.roundTrips) / decisions).toFixed(2)}` +
    // Na memória, cada gateway tem o seu mapa; no Redis, os três leem o mesmo DBSIZE.
    `\n  clientes com estado: ${st === 'memory' ? `${tracked.join(' + ')} (um mapa por gateway)` : `${tracked[0]} (chaves no Redis)`}\n`);
}
