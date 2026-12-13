// Experimento 7: quanto o caminho pelo gateway acrescenta de latência (p50/p99).
//
//   docker compose up -d
//   docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
//   REDIS_TIMEOUT=1ms docker compose up -d     # o timeout curto demais (ver o NOTES.md)
//
// Mesma requisição (GET de um link que existe, regra read-link), à mesma taxa, em duas fases
// medidas: direto no upstream e pela entrada do sistema (nginx → gateway → upstream). Antes, um
// aquecimento descartado bate nos dois, para o JIT das JVMs esquentar. Sem ele, a comparação
// mediria o JIT, não o gateway.
//
// Pelo gateway, cada requisição vem de um entre 100 mil usuários sorteados, longe do limite. No
// fim, o script mostra o tempo da decisão medido dentro dos gateways e quantas decisões caíram
// no fail-open por timeout: com 50 ms, nenhuma é o esperado.
import http from 'k6/http';
import { check } from 'k6';
import { GATEWAY_NODES, GATEWAY_URL, UPSTREAM_URL, readCounter, seedLink, sumNodes, waitFor } from './lib/gateway.js';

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
    'http_req_duration{scenario:direct}': ['p(50)<1000', 'p(99)<1000'],
    'http_req_duration{scenario:gateway}': ['p(50)<1000', 'p(99)<1000'],
    'http_req_failed{scenario:gateway}': ['rate<0.01'],
  },
};

export function setup() {
  waitFor(GATEWAY_URL);
  waitFor(UPSTREAM_URL);
  return { code: seedLink(), before: nodeTotals() };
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
  return {
    rejected: sumNodes('ratelimit_decisions_total', 'decision="rejected"'),
    failOpen: sumNodes('ratelimit_decisions_total', 'decision="fail-open"'),
    timeouts: sumNodes('ratelimit_store_errors_total', 'reason="timeout"'),
    decisions: sumNodes('ratelimit_decision_duration_seconds_count'),
    decisionSeconds: sumNodes('ratelimit_decision_duration_seconds_sum'),
  };
}

export function teardown(data) {
  const now = nodeTotals();
  const delta = (k) => now[k] - data.before[k];
  const meanUs = (delta('decisionSeconds') / delta('decisions')) * 1e6;
  // Percentis dos últimos ~2 min, por gateway: cobrem a fase medida, não o aquecimento.
  const us = (url, q) => (readCounter(url, 'ratelimit_decision_duration_seconds', 'result="ok"', `quantile="${q}"`) * 1e6).toFixed(0);
  const quantiles = GATEWAY_NODES.map((url) => `${us(url, '0.5')} / ${us(url, '0.99')}`).join('  |  ');
  console.log(`\n  429 durante a carga: ${delta('rejected')}` +
    `\n  decisões: ${delta('decisions')}, tempo médio dentro do gateway (com o aquecimento): ${meanUs.toFixed(1)} µs` +
    `\n  decisão p50 / p99 por gateway (Redis respondeu), fase medida: ${quantiles} µs` +
    `\n  timeouts do Redis: ${delta('timeouts')}, decisões em fail-open: ${delta('failOpen')}` +
    `\n  baldes no Redis: ${readCounter(GATEWAY_NODES[0], 'ratelimit_buckets_tracked')}\n`);
}
