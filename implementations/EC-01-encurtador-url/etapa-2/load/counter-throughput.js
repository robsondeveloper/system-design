// Custo de cada contador correto sob disputa: VUS usuários criando links sem parar (modelo
// fechado: cada VU espera a resposta antes da próxima criação).
//
//   COUNTER=update-returning docker compose up -d
//   docker compose run --rm k6 run /scripts/counter-throughput.js
//   (repita com select-for-update e sequence; e com naive, para ver o custo dos retries)
//
// A taxa de criação real do curso é ~12/s, e ali qualquer contador correto serve. O teste
// mostra o que acontece quando a linha do contador vira o gargalo.
// Duas fases iguais: o aquecimento deixa o JIT compilar e é descartado; vale o "measure".
import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';
import { BASE_URL, readCounter, readLabel, waitForApp } from './lib/shortener.js';

const VUS = Number(__ENV.VUS || 50);
const WARMUP = __ENV.WARMUP || '20s';
const DURATION = __ENV.DURATION || '30s';

export const options = {
  scenarios: {
    warmup: { executor: 'constant-vus', vus: VUS, duration: WARMUP },
    measure: { executor: 'constant-vus', vus: VUS, duration: DURATION, startTime: WARMUP },
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  // Os thresholds triviais só existem para o resumo mostrar as métricas do cenário "measure".
  thresholds: {
    'http_req_duration{scenario:measure}': ['p(50)>=0', 'p(95)>=0', 'p(99)>=0'],
    'http_req_failed{scenario:measure}': ['rate>=0'],
    'http_reqs{scenario:measure}': ['count>=0'],
  },
};

const runId = Date.now().toString(36);

export function setup() {
  waitForApp();
  return { retriesBefore: readCounter('code_generation_retries_total') };
}

export default function () {
  const url = `https://example.com/throughput/${runId}/${exec.vu.idInTest}/${exec.vu.iterationInInstance}`;
  const res = http.post(`${BASE_URL}/api/links`, JSON.stringify({ url }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'POST /api/links' },
  });
  check(res, { 'criou o link (201)': (r) => r.status === 201 });
}

export function teardown(data) {
  const retries = readCounter('code_generation_retries_total') - data.retriesBefore;
  console.log(`\n  contador: ${readLabel('shortener_config', 'counter')}; retries no teste inteiro (aquecimento incluído): ${retries}\n`);
}
