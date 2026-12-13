// Experimento 1 — lab do curso: cria um link e dispara 200 requisições para ele.
// Etapas 1 e 2 (sem cache): 200 leituras no banco. Etapa 3 (com cache): 1.
//
//   docker compose run --rm k6 run /scripts/lab-200-redirects.js
//   docker compose run --rm -e VUS=200 k6 run /scripts/lab-200-redirects.js   # os 200 ao mesmo tempo
//
// Com VUS=200, os 200 cliques chegam juntos num link que ninguém clicou ainda: o pior caso do
// cache-aside (cache stampede). Compare com COALESCE=false no "up".
//
// Sem aquecimento de propósito: o resultado aqui é uma contagem de leituras, que não depende
// do JIT. Latência sob carga é com o hot-key.js, que tem aquecimento.
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, cacheConfig, cacheStats, createLink, describeCacheDelta, waitForApp } from './lib/shortener.js';

const REQUESTS = Number(__ENV.REQUESTS || 200);
const VUS = Number(__ENV.VUS || 10);

export const options = {
  scenarios: {
    lab: { executor: 'shared-iterations', vus: VUS, iterations: REQUESTS },
  },
};

export function setup() {
  waitForApp();
  const code = createLink(`https://example.com/lab/${Date.now()}`);
  return { code, before: cacheStats() };
}

export default function (data) {
  // redirects: 0 → o k6 não segue o Location; medimos só o nosso servidor.
  const res = http.get(`${BASE_URL}/${data.code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  check(res, { 'redirect 302': (r) => r.status === 302 });
}

export function teardown(data) {
  console.log(`\n  ${cacheConfig()}, ${VUS} VUs, código ${data.code}\n  ${describeCacheDelta(data.before, cacheStats())}\n`);
}
