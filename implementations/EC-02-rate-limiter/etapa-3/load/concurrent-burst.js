// Experimentos 4 e 5: rajada concorrente de um só cliente, distribuída pelo nginx entre os
// três gateways.
//
//   STORE=memory docker compose up -d        # 4. contadores locais mentem
//   STORE=redis-naive docker compose up -d   # 5. Redis sem atomicidade
//   docker compose up -d                     # 5. Redis com script Lua (padrão)
//   docker compose run --rm k6 run /scripts/concurrent-burst.js
//
// 500 VUs mandam uma requisição cada, ao mesmo tempo, com o mesmo X-User-Id. O nginx as
// espalha em round-robin, ~167 por gateway. No fim, compara o que chegou ao upstream (a
// verdade) com o limite, e mostra quantas cada gateway deixou passar.
//
// O que se espera, por STORE (limite 100):
// - memory: cada gateway deixa passar 100 do que viu → ~300.
// - redis-naive: mais que 100; quanto, depende de quantas leituras se sobrepõem.
// - redis-lua: 100 (no token bucket, mais as 1–2 fichas que entram durante a rajada).
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { GATEWAY_NODES, GATEWAY_URL, UPSTREAM_URL, algorithm, allowedPerNode, probe, readCounter, sleepUntil, store, waitFor } from './lib/gateway.js';

const REQUESTS = Number(__ENV.REQUESTS || 500);
// Quantas ao mesmo tempo. Padrão: todas. Com VUS=50, as 500 saem 50 de cada vez, e no modo
// ingênuo menos leituras se sobrepõem: o vazamento diminui, mas não some.
const VUS = Number(__ENV.VUS || REQUESTS);
const allowed = new Counter('allowed');
const rejected = new Counter('rejected');

export const options = {
  scenarios: {
    burst: { executor: 'shared-iterations', vus: VUS, iterations: REQUESTS },
  },
};

export function setup() {
  waitFor(GATEWAY_URL);
  GATEWAY_NODES.forEach((url) => waitFor(url));
  waitFor(UPSTREAM_URL);
  const { limit, resetMs } = probe();
  // Se a janela virasse no meio da rajada, passariam até 2 × limite: com menos de 10 s
  // sobrando, espera a janela seguinte começar.
  if (resetMs - Date.now() < 10_000) sleepUntil(resetMs + 500);
  return {
    limit,
    alg: algorithm(),
    store: store(),
    user: `burst-${Date.now()}`,
    startedAt: Date.now(),
    hitsBefore: readCounter(UPSTREAM_URL, 'upstream_requests_total'),
    nodesBefore: allowedPerNode(),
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
  const perNode = allowedPerNode().map((v, i) => v - data.nodesBefore[i]);
  // Token bucket: teto = capacidade + refill (limite/60 s, o padrão derivado) durante a rajada.
  const elapsedS = (Date.now() - data.startedAt) / 1000;
  const refill = data.alg === 'token-bucket' ? Math.ceil((elapsedS * data.limit) / 60) : 0;
  const max = data.limit + refill;
  console.log(`\n  ${data.alg} / ${data.store}, limite ${data.limit}, ${REQUESTS} requisições (${VUS} por vez) em ${elapsedS.toFixed(1)} s:` +
    `\n    chegaram ao upstream: ${hits} (${(hits / data.limit).toFixed(2)} × o limite; teto correto: ${max})` +
    `\n    permitidas por gateway: ${perNode.join(' / ')}\n`);
  if (data.store === 'redis-lua') {
    check(null, { 'redis-lua: chegaram ao upstream entre o limite e o teto': () => hits >= data.limit && hits <= max });
  } else {
    // Nos outros dois o vazamento é o resultado esperado: o check documenta que ele aconteceu.
    check(null, { [`${data.store}: o limite vazou (passaram mais que o teto)`]: () => hits > max });
  }
}
