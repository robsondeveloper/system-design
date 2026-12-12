// Experimento 5 — hot key: carga num único código (o link viral).
// Na Etapa 1 cada redirect vai ao banco; a Etapa 3 repete o teste com cache.
//
//   docker compose run --rm k6 run /scripts/hot-key.js
//   docker compose run --rm -e RATE=2000 k6 run /scripts/hot-key.js
//
// Em outro terminal, durante a fase de medição, a CPU do Postgres:
//   docker stats ec01-etapa2-postgres-1 ec01-etapa2-app-1
//
// Duas fases com a mesma taxa: o aquecimento deixa o JIT compilar o caminho quente e é
// descartado; o p99 que vale é o do cenário "measure".
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, createLink, readCounter, waitForApp } from './lib/shortener.js';

const RATE = Number(__ENV.RATE || 1000);
const WARMUP = __ENV.WARMUP || '30s';
const DURATION = __ENV.DURATION || '60s';

const scenario = (extra) => ({
  executor: 'constant-arrival-rate',
  rate: RATE,
  timeUnit: '1s',
  preAllocatedVUs: 50,
  maxVUs: 500,
  ...extra,
});

export const options = {
  scenarios: {
    warmup: scenario({ duration: WARMUP }),
    measure: scenario({ duration: DURATION, startTime: WARMUP }),
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  // Os thresholds triviais só existem para o resumo mostrar as métricas do cenário "measure".
  thresholds: {
    'http_req_duration{scenario:measure}': ['p(99)>=0'],
    'http_req_failed{scenario:measure}': ['rate>=0'],
    'iterations{scenario:measure}': ['count>=0'],
    'dropped_iterations{scenario:measure}': ['count>=0'],
  },
};

export function setup() {
  waitForApp();
  const code = createLink(`https://example.com/viral/${Date.now()}`);
  return {
    code,
    readsBefore: readCounter('db_reads_total'),
    redirectsBefore: readCounter('redirects_total'),
  };
}

export default function (data) {
  const res = http.get(`${BASE_URL}/${data.code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  check(res, { 'redirect 302': (r) => r.status === 302 });
}

export function teardown(data) {
  // Contadores do servidor, aquecimento incluído. A razão leituras/redirect não depende disso.
  const reads = readCounter('db_reads_total') - data.readsBefore;
  const redirects = readCounter('redirects_total') - data.redirectsBefore;
  console.log(`\n  ${redirects} redirects, ${reads} leituras no banco → ${(reads / redirects).toFixed(3)} leitura(s) por redirect\n`);
}
