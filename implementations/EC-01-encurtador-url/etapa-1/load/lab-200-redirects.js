// Experimento 1 — lab do curso: cria um link e dispara 200 requisições para ele.
// Etapa 1 (sem cache): 200 leituras no banco. Etapa 3 (com cache): 1.
//
//   docker compose run --rm k6 run /scripts/lab-200-redirects.js
//
// Sem aquecimento de propósito: o resultado aqui é uma contagem de leituras, que não depende
// do JIT. Latência sob carga é com o hot-key.js, que tem aquecimento.
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, createLink, readCounter, waitForApp } from './lib/shortener.js';

const REQUESTS = Number(__ENV.REQUESTS || 200);

export const options = {
  scenarios: {
    lab: { executor: 'shared-iterations', vus: 10, iterations: REQUESTS },
  },
};

export function setup() {
  waitForApp();
  const code = createLink(`https://example.com/lab/${Date.now()}`);
  return {
    code,
    readsBefore: readCounter('db_reads_total'),
    redirectsBefore: readCounter('redirects_total'),
  };
}

export default function (data) {
  // redirects: 0 → o k6 não segue o Location; medimos só o nosso servidor.
  const res = http.get(`${BASE_URL}/${data.code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  check(res, { 'redirect 302': (r) => r.status === 302 });
}

export function teardown(data) {
  const reads = readCounter('db_reads_total') - data.readsBefore;
  const redirects = readCounter('redirects_total') - data.redirectsBefore;
  console.log(`\n  código ${data.code}: ${redirects} redirects servidos, ${reads} leituras no banco\n`);
}
