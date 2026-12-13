// Regressão do critério de aceite da Etapa 3, agora com a regra de verdade e o timeout de 50 ms:
// 500 requisições simultâneas do mesmo cliente em POST /api/links (create-link, capacidade 100),
// espalhadas pelo nginx entre os três gateways → 100 chegam ao upstream.
//
//   docker compose up -d
//   docker compose run --rm k6 run /scripts/concurrent-burst.js
//
// O que pode dar errado nesta etapa: a rajada enfileira 500 scripts no Redis de uma vez, e um
// comando que demore mais que o timeout vira fail-open, passando sem limite. O script conta
// esses casos à parte.
import { check } from 'k6';
import { GATEWAY_NODES, GATEWAY_URL, UPSTREAM_URL, createLink, readCounter, sumNodes, waitFor } from './lib/gateway.js';

const REQUESTS = Number(__ENV.REQUESTS || 500);
const VUS = Number(__ENV.VUS || REQUESTS);
const CAPACITY = 100;

export const options = {
  scenarios: {
    burst: { executor: 'shared-iterations', vus: VUS, iterations: REQUESTS },
  },
};

const allowedPerNode = () => GATEWAY_NODES.map((url) => readCounter(url, 'ratelimit_decisions_total', 'rule="create-link"', 'decision="allowed"'));

export function setup() {
  waitFor(GATEWAY_URL);
  GATEWAY_NODES.forEach((url) => waitFor(url));
  waitFor(UPSTREAM_URL);
  return {
    user: `burst-${Date.now()}`,
    startedAt: Date.now(),
    hitsBefore: readCounter(UPSTREAM_URL, 'upstream_requests_total', 'route="create_link"'),
    nodesBefore: allowedPerNode(),
    failOpenBefore: sumNodes('ratelimit_decisions_total', 'rule="create-link"', 'decision="fail-open"'),
  };
}

export default function (data) {
  createLink(data.user);
}

export function teardown(data) {
  const hits = readCounter(UPSTREAM_URL, 'upstream_requests_total', 'route="create_link"') - data.hitsBefore;
  const perNode = allowedPerNode().map((v, i) => v - data.nodesBefore[i]);
  const failOpen = sumNodes('ratelimit_decisions_total', 'rule="create-link"', 'decision="fail-open"') - data.failOpenBefore;
  // Teto: a capacidade mais as fichas que entram durante a rajada (100/min).
  const elapsedS = (Date.now() - data.startedAt) / 1000;
  const max = CAPACITY + Math.ceil((elapsedS * CAPACITY) / 60);
  console.log(`\n  create-link, capacidade ${CAPACITY}, ${REQUESTS} requisições (${VUS} por vez) em ${elapsedS.toFixed(1)} s:` +
    `\n    chegaram ao upstream: ${hits} (teto correto: ${max})` +
    `\n    permitidas por gateway: ${perNode.join(' / ')}` +
    `\n    passaram em fail-open (timeout do Redis durante a rajada): ${failOpen}\n`);
  check(null, {
    'chegaram ao upstream entre a capacidade e o teto': () => hits >= CAPACITY && hits <= max,
    'nenhuma passou por fail-open': () => failOpen === 0,
  });
}
