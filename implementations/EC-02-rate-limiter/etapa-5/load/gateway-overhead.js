// Experimento 7: quanto o caminho pelo gateway acrescenta de latência (p50/p99).
//
//   docker compose up -d
//   docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js              # 100 mil usuários
//   docker compose run --rm -e RATE=2000 -e USERS=100 k6 run /scripts/gateway-overhead.js # 100 usuários
//
// Mesma requisição (GET de um link que existe, regra read-link), à mesma taxa, em duas fases
// medidas: direto no upstream e pela entrada do sistema (nginx → gateway → upstream). Antes, um
// aquecimento descartado bate nos dois, para o JIT das JVMs esquentar. Sem ele, a comparação
// mediria o JIT, não o gateway.
//
// Pelo gateway, cada requisição vem de um entre USERS usuários sorteados (padrão 100 mil), longe do
// limite. Na Etapa 5 a leitura é periodic, e o número de usuários decide quanto o contador local
// ajuda: com 100 mil, quase toda requisição é o primeiro contato de alguém (uma ida ao Redis);
// com 100, cada usuário faz ~7 requisições por segundo em cada gateway, e quase nenhuma vai ao
// Redis. No fim, o tempo da decisão medido dentro dos gateways e as idas ao Redis.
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
    // Etapa 5: idas ao Redis da regra de leitura, por motivo.
    firstContacts: sumNodes('ratelimit_redis_calls_total', 'op="first-contact"', 'rule="read-link"'),
    syncs: sumNodes('ratelimit_redis_calls_total', 'op="sync"', 'rule="read-link"'),
    acquires: sumNodes('ratelimit_redis_calls_total', 'op="acquire"', 'rule="read-link"'),
  };
}

export function teardown(data) {
  const now = nodeTotals();
  const delta = (k) => now[k] - data.before[k];
  const meanUs = (delta('decisionSeconds') / delta('decisions')) * 1e6;
  // Percentis dos últimos ~2 min, por gateway: cobrem a fase medida, não o aquecimento.
  const us = (url, q) => (readCounter(url, 'ratelimit_decision_duration_seconds', 'result="ok"', 'source="local"', `quantile="${q}"`) * 1e6).toFixed(0);
  const quantiles = GATEWAY_NODES.map((url) => `${us(url, '0.5')} / ${us(url, '0.99')}`).join('  |  ');
  const redisCalls = delta('firstContacts') + delta('syncs') + delta('acquires');
  console.log(`\n  429 durante a carga: ${delta('rejected')}` +
    `\n  decisões: ${delta('decisions')}, tempo médio dentro do gateway (com o aquecimento): ${meanUs.toFixed(1)} µs` +
    `\n  decisão local p50 / p99 por gateway, fase medida: ${quantiles} µs` +
    `\n  idas ao Redis da leitura: ${redisCalls} (primeiro contato ${delta('firstContacts')}, acerto ${delta('syncs')}),` +
    ` ${(redisCalls / delta('decisions')).toFixed(3)} por decisão` +
    `\n  timeouts do Redis: ${delta('timeouts')}, decisões em fail-open: ${delta('failOpen')}` +
    `\n  baldes locais no gateway-1: ${readCounter(GATEWAY_NODES[0], 'ratelimit_local_buckets')}\n`);
}
