// Experimento 5 — hot key: carga num único código (o link viral).
// Compare as camadas do cache no mesmo build:
//
//   LOCAL_CACHE_SIZE=0 REDIS_CACHE=false docker compose up -d   # sem cache (Etapa 2)
//   LOCAL_CACHE_SIZE=0 docker compose up -d                     # só o Redis
//   docker compose up -d                                        # LRU local + Redis (padrão)
//   docker compose run --rm -e RATE=8000 k6 run /scripts/hot-key.js
//
// Em outro terminal, durante a fase de medição, a CPU de cada peça:
//   docker stats ec01-etapa3-postgres-1 ec01-etapa3-redis-1 ec01-etapa3-app-1
//
// Duas fases com a mesma taxa: o aquecimento deixa o JIT compilar o caminho quente e é
// descartado; o p99 que vale é o do cenário "measure".
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, cacheConfig, cacheStats, createLink, describeCacheDelta, waitForApp } from './lib/shortener.js';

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
  return { code, before: cacheStats() };
}

export default function (data) {
  const res = http.get(`${BASE_URL}/${data.code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  check(res, { 'redirect 302': (r) => r.status === 302 });
}

export function teardown(data) {
  // Contadores do servidor, aquecimento incluído. A razão leituras/redirect não depende disso.
  console.log(`\n  ${cacheConfig()}, ${RATE}/s\n  ${describeCacheDelta(data.before, cacheStats())}\n`);
}
