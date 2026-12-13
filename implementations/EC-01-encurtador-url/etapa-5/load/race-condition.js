// Experimento 4 — race condition no contador: CREATIONS criações disparadas ao mesmo tempo,
// CONCURRENCY em paralelo, e a contagem do que o contador repetiu.
//
//   COUNTER=naive docker compose up -d
//   docker compose run --rm k6 run /scripts/race-condition.js
//   (repita com COUNTER=naive-transaction, update-returning, select-for-update e sequence)
//
// Um número repetido não chega ao cliente como código repetido: o INSERT esbarra na PRIMARY
// KEY e o serviço tenta de novo. Por isso o script conta as repetições pelos retries
// (code_generation_retries_total) e os casos em que as 10 tentativas acabaram (500).
import http from 'k6/http';
import { BASE_URL, readCounter, readLabel, waitForApp } from './lib/shortener.js';

const CREATIONS = Number(__ENV.CREATIONS || 500);
const CONCURRENCY = Number(__ENV.CONCURRENCY || 50);

export const options = {
  vus: 1,
  iterations: 1,
  // Um único VU dispara tudo com http.batch, até CONCURRENCY requisições em voo. Assim as
  // respostas ficam todas no mesmo VU, e dá para contar os códigos distintos.
  batch: CONCURRENCY,
  batchPerHost: CONCURRENCY,
};

export function setup() {
  waitForApp();
}

export default function () {
  const runId = Date.now().toString(36);
  const retriesBefore = readCounter('code_generation_retries_total');

  const requests = [];
  for (let i = 0; i < CREATIONS; i++) {
    requests.push({
      method: 'POST',
      url: `${BASE_URL}/api/links`,
      body: JSON.stringify({ url: `https://example.com/race/${runId}/${i}` }),
      params: {
        headers: { 'Content-Type': 'application/json' },
        tags: { name: 'POST /api/links' },
        responseCallback: http.expectedStatuses(201),
      },
    });
  }
  const started = Date.now();
  const responses = http.batch(requests);
  const seconds = (Date.now() - started) / 1000;

  const statuses = {};
  const codes = new Set();
  let created = 0;
  for (const res of responses) {
    statuses[res.status] = (statuses[res.status] || 0) + 1;
    if (res.status === 201) {
      created++;
      codes.add(res.json('code'));
    }
  }
  const retries = readCounter('code_generation_retries_total') - retriesBefore;

  console.log([
    '',
    `  contador: ${readLabel('shortener_config', 'counter')}   (${CREATIONS} criações, ${CONCURRENCY} em paralelo, ${seconds.toFixed(2)} s)`,
    `  status: ${Object.entries(statuses).map(([s, n]) => `${s} × ${n}`).join(', ')}`,
    `  códigos distintos entre os 201: ${codes.size} de ${created}`,
    `  números repetidos pelo contador (retries): ${retries}`,
    `  criações que esgotaram as tentativas (500): ${statuses[500] || 0}`,
    '',
  ].join('\n'));
}
