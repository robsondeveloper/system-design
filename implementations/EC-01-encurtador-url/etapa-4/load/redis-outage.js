// Experimento 7 — o Redis cai durante a carga. A latência sobe; a taxa de erro não.
// Rode pelo redis-outage.sh, que derruba e devolve o Redis nos momentos certos:
//
//   LOCAL_CACHE_SIZE=0 docker compose up -d
//   load/redis-outage.sh stop     # Redis desligado: conexão recusada
//   load/redis-outage.sh pause    # Redis travado: conexão aberta, nenhuma resposta
//
// Cliques espalhados por LINKS códigos (não uma hot key), a uma taxa constante, em quatro fases
// seguidas de PHASE segundos cada uma (o aquecimento também):
//   warmup (descartado) → before (Redis ok) → during (Redis fora) → after (Redis de volta)
// Cada fase tem a própria latência e taxa de erro no resumo.
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, cacheConfig, cacheStats, describeCacheDelta, waitForApp } from './lib/shortener.js';

const LINKS = Number(__ENV.LINKS || 2000);
const RATE = Number(__ENV.RATE || 2000);
const PHASE = Number(__ENV.PHASE || 30);
const PHASES = ['warmup', 'before', 'during', 'after'];

const scenarios = {};
const thresholds = {};
PHASES.forEach((name, i) => {
  scenarios[name] = {
    executor: 'constant-arrival-rate',
    rate: RATE,
    timeUnit: '1s',
    duration: `${PHASE}s`,
    startTime: `${i * PHASE}s`,
    preAllocatedVUs: 100,
    maxVUs: 1000,
  };
  if (name !== 'warmup') {
    thresholds[`http_req_duration{scenario:${name}}`] = ['p(99)>=0'];
    thresholds[`http_req_failed{scenario:${name}}`] = ['rate>=0'];
    thresholds[`dropped_iterations{scenario:${name}}`] = ['count>=0'];
  }
});

export const options = { scenarios, thresholds, summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'] };

export function setup() {
  waitForApp();
  // Cria os links em lotes de 100 requisições paralelas.
  const codes = [];
  for (let i = 0; i < LINKS; i += 100) {
    const batch = [];
    for (let j = i; j < Math.min(i + 100, LINKS); j++) {
      batch.push(['POST', `${BASE_URL}/api/links`, JSON.stringify({ url: `https://example.com/outage/${Date.now()}/${j}` }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: 'POST /api/links' } }]);
    }
    for (const res of http.batch(batch)) {
      if (res.status !== 201) throw new Error(`POST /api/links devolveu ${res.status}`);
      codes.push(res.json('code'));
    }
  }
  // O redis-outage.sh espera esta linha para começar a contar o tempo das fases.
  console.log(`FASES COMEÇAM AGORA: ${PHASE}s cada, ${RATE}/s, ${LINKS} links`);
  return { codes, before: cacheStats() };
}

export default function (data) {
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE_URL}/${code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  check(res, { 'redirect 302': (r) => r.status === 302 });
}

export function teardown(data) {
  console.log(`\n  ${cacheConfig()}\n  ${describeCacheDelta(data.before, cacheStats())}\n`);
}
