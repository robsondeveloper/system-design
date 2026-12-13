// Etapa 5, experimento 1 — contar os cliques do link viral sem atrasar o redirect.
// A mesma carga num único código, mudando só onde o +1 acontece:
//
//   CLICKS=none   docker compose up -d     # sem contagem: o redirect da Etapa 4
//   CLICKS=db     docker compose up -d     # um UPDATE por clique (o "antes")
//   CLICKS=redis  docker compose up -d     # HINCRBY por clique + consolidação
//   docker compose up -d                   # memory (padrão): soma local + consolidação
//   docker compose run --rm -e RATE=4000 k6 run /scripts/clicks.js
//
// Duas fases com a mesma taxa: o aquecimento é descartado; o p99 que vale é o do "measure".
// No fim, espera a consolidação e confere o número do stats contra os 302 que o k6 recebeu
// (a métrica redirects_302 do resumo, contada no cliente: sobrevive à morte de uma instância,
// ao contrário dos contadores do /metrics).
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';
import { BASE_URL, clickStats, createLink, linkStats, readLabel, waitForApp } from './lib/shortener.js';

const RATE = Number(__ENV.RATE || 2000);
const WARMUP = __ENV.WARMUP || '20s';
const DURATION = __ENV.DURATION || '30s';
// Espera depois da carga, para a última rodada de consolidação (5 s por padrão) acontecer.
const SETTLE = Number(__ENV.SETTLE || 8);

const redirects302 = new Counter('redirects_302');

const scenario = (extra) => ({
  executor: 'constant-arrival-rate',
  rate: RATE,
  timeUnit: '1s',
  preAllocatedVUs: 100,
  maxVUs: 1000,
  ...extra,
});

export const options = {
  scenarios: {
    warmup: scenario({ duration: WARMUP }),
    measure: scenario({ duration: DURATION, startTime: WARMUP }),
  },
  setupTimeout: '120s',
  teardownTimeout: '60s',
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    'http_req_duration{scenario:measure}': ['p(50)>=0', 'p(95)>=0', 'p(99)>=0'],
    'http_req_failed{scenario:measure}': ['rate>=0'],
    'dropped_iterations{scenario:measure}': ['count>=0'],
    'redirects_302': ['count>=0'],
  },
};

export function setup() {
  waitForApp();
  const code = createLink(`https://example.com/viral/${Date.now()}`);
  console.log(`\n  FASES COMEÇAM AGORA code=${code}\n`);
  return { code, before: clickStats() };
}

export default function (data) {
  const res = http.get(`${BASE_URL}/${data.code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  if (check(res, { 'redirect 302': (r) => r.status === 302 })) redirects302.add(1);
}

export function teardown(data) {
  sleep(SETTLE);
  const after = clickStats();
  const d = {};
  for (const k of Object.keys(after)) d[k] = after[k] - data.before[k];
  const stats = linkStats(data.code);
  console.log(`\n  click_strategy=${readLabel('shortener_config', 'click_strategy')}, ${RATE}/s`
    + `\n  servidor: ${d.found} redirects 302 → ${d.recorded} cliques contados, ${d.lost} perdidos`
    + `\n  Postgres: ${d.clickWrites} escritas de cliques (${(d.clickWrites / Math.max(d.found, 1)).toFixed(4)} por redirect),`
    + ` ${d.persisted} cliques gravados, ${d.dbReads} leituras de redirect`
    + `\n  stats.clicks=${stats.clicks} (compare com redirects_302 no resumo do k6)\n`);
}
