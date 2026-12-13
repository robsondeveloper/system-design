// Experimento — o cliente que obedece o Retry-After.
//
//   RATE_LIMIT=10 ALGORITHM=<algoritmo> docker compose up -d
//   docker compose run --rm k6 run /scripts/obedient-client.js
//
// Um cliente manda requisições sem parar e, ao levar 429, dorme exatamente o Retry-After antes
// de tentar de novo. Se o Retry-After vem do estado do algoritmo e está certo, nenhum 429 é
// seguido de outro 429: quem obedece nunca é barrado duas vezes seguidas.
// A sequência de permitidas também mostra a "forma" de cada algoritmo: rajadas por minuto
// (fixed window e sliding log) ou rajada e depois uma a cada 6 s (token bucket).
import http from 'k6/http';
import { check, sleep } from 'k6';
import { GATEWAY_URL, algorithm, probe, waitFor } from './lib/gateway.js';

const DURATION_S = Number(__ENV.DURATION_S || 130);

export const options = { vus: 1, iterations: 1 };

export function setup() {
  waitFor(GATEWAY_URL);
  return { alg: algorithm(), limit: probe().limit };
}

export default function (data) {
  const user = `obedient-${Date.now()}`;
  const start = Date.now();
  let allowed = 0;
  let rejected = 0;
  let consecutive429 = 0;
  let lastWas429 = false;
  const timeline = [];   // segundos desde o início em que cada permitida passou

  while (Date.now() - start < DURATION_S * 1000) {
    const res = http.get(`${GATEWAY_URL}/api/links/abc`, {
      headers: { 'X-User-Id': user },
      tags: { name: 'GET /api/links/{code}' },
      responseCallback: http.expectedStatuses(404, 429),
    });
    if (res.status === 429) {
      rejected++;
      if (lastWas429) consecutive429++;
      lastWas429 = true;
      sleep(Number(res.headers['Retry-After']));
    } else {
      allowed++;
      lastWas429 = false;
      timeline.push(Math.round((Date.now() - start) / 100) / 10);
    }
  }

  console.log(`\n  algoritmo: ${data.alg}, limite/capacidade: ${data.limit}, ${DURATION_S} s`);
  console.log(`  permitidas: ${allowed} (${(allowed / (DURATION_S / 60)).toFixed(1)}/min), 429: ${rejected}, 429 logo depois de esperar o Retry-After: ${consecutive429}`);
  console.log(`  instantes das permitidas (s): ${timeline.join(' ')}\n`);
  check(null, { 'quem obedece o Retry-After nunca leva dois 429 seguidos': () => consecutive429 === 0 });
}
