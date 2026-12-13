// Linha de base para os Experimentos 4 e 5 (Etapa 3): rajada concorrente de um só cliente.
//
//   docker compose up -d                     # limite padrão: 100/min
//   docker compose run --rm k6 run /scripts/concurrent-burst.js
//
// 500 VUs mandam uma requisição cada, ao mesmo tempo, com o mesmo X-User-Id.
// Com um gateway e o contador atômico em memória, passam exatamente 100 no fixed window e no
// sliding log. No token bucket passam 100 mais as fichas que entram durante a rajada
// (1,67/s: 1 ou 2 a mais numa rajada de ~1 s), o que é o algoritmo funcionando, não vazamento.
// Na Etapa 3, com 3 gateways e estado local, o mesmo script mostra quanto o limite vaza.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { GATEWAY_URL, UPSTREAM_URL, algorithm, probe, readCounter, sleepUntil, waitFor } from './lib/gateway.js';

const REQUESTS = Number(__ENV.REQUESTS || 500);
const allowed = new Counter('allowed');
const rejected = new Counter('rejected');

export const options = {
  scenarios: {
    burst: { executor: 'per-vu-iterations', vus: REQUESTS, iterations: 1 },
  },
};

export function setup() {
  waitFor(GATEWAY_URL);
  waitFor(UPSTREAM_URL);
  const { limit, resetMs } = probe();
  // Se a janela virasse no meio da rajada, passariam até 2 × limite: com menos de 10 s
  // sobrando, espera a janela seguinte começar.
  if (resetMs - Date.now() < 10_000) sleepUntil(resetMs + 500);
  return {
    limit,
    alg: algorithm(),
    user: `burst-${Date.now()}`,
    startedAt: Date.now(),
    hitsBefore: readCounter(UPSTREAM_URL, 'upstream_requests_total'),
  };
}

export default function (data) {
  const res = http.get(`${GATEWAY_URL}/api/links/abc`, {
    headers: { 'X-User-Id': data.user },
    tags: { name: 'GET /api/links/{code}' },
    responseCallback: http.expectedStatuses(404, 429),
  });
  if (res.status === 429) rejected.add(1);
  else allowed.add(1);
}

export function teardown(data) {
  const hits = readCounter(UPSTREAM_URL, 'upstream_requests_total') - data.hitsBefore;
  // Token bucket: teto = capacidade + refill (limite/60 s, o padrão derivado) durante a rajada.
  const elapsedS = (Date.now() - data.startedAt) / 1000;
  const max = data.alg === 'token-bucket' ? data.limit + Math.ceil((elapsedS * data.limit) / 60) : data.limit;
  console.log(`\n  ${data.alg}, limite ${data.limit}, ${REQUESTS} requisições concorrentes em ${elapsedS.toFixed(1)} s: ` +
    `${hits} chegaram ao upstream (teto: ${max})\n`);
  check(null, { 'chegaram ao upstream entre "limite" e o teto': () => hits >= data.limit && hits <= max });
}
