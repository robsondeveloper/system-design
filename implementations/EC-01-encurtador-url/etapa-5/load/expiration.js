// Etapa 5, experimento 3 — um link viral expira no meio da carga.
//
//   docker compose run --rm -e RATE=2000 k6 run /scripts/expiration.js
//
// O link é criado com expires_at = agora + EXPIRES_IN segundos e recebe RATE cliques/s até
// EXPIRES_IN + AFTER segundos. Cada resposta é classificada pelo relógio do k6: 302 depois do
// expires_at é um link vencido que ainda redirecionou (cache velho). O k6 e os apps rodam na mesma
// máquina e leem o mesmo relógio; uma margem de 10 ms cobre a ida da requisição.
import http from 'k6/http';
import { Counter } from 'k6/metrics';
import { BASE_URL, cacheStats, createExpiringLink, waitForApp } from './lib/shortener.js';

const RATE = Number(__ENV.RATE || 2000);
const EXPIRES_IN = Number(__ENV.EXPIRES_IN || 20);
const AFTER = Number(__ENV.AFTER || 20);
const MARGIN_MS = 10;

const okBefore = new Counter('redirect_302_before_expiry');
const goneBefore = new Counter('gone_410_before_expiry');
const okAfter = new Counter('redirect_302_after_expiry');
const goneAfter = new Counter('gone_410_after_expiry');

export const options = {
  scenarios: {
    clicks: {
      executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s',
      duration: `${EXPIRES_IN + AFTER}s`, preAllocatedVUs: 100, maxVUs: 1000,
    },
  },
  setupTimeout: '120s',
  summaryTrendStats: ['avg', 'p(50)', 'p(99)', 'max'],
  thresholds: {
    redirect_302_before_expiry: ['count>=0'], gone_410_before_expiry: ['count>=0'],
    redirect_302_after_expiry: ['count>=0'], gone_410_after_expiry: ['count>=0'],
  },
};

export function setup() {
  waitForApp();
  // O aquecimento do JIT fica de fora: aqui o que se mede é correção, não latência.
  const expiresAt = Date.now() + EXPIRES_IN * 1000 + 2000; // +2 s: o tempo de o cenário começar
  const code = createExpiringLink(`https://example.com/promo/${Date.now()}`, new Date(expiresAt).toISOString());
  return { code, expiresAt, before: cacheStats() };
}

export default function (data) {
  const sent = Date.now();
  const res = http.get(`${BASE_URL}/${data.code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  const after = sent > data.expiresAt + MARGIN_MS;
  const before = Date.now() < data.expiresAt - MARGIN_MS;
  if (res.status === 302 && after) okAfter.add(1);
  else if (res.status === 302) okBefore.add(1);
  else if (res.status === 410 && before) goneBefore.add(1);
  else if (res.status === 410) goneAfter.add(1);
}

export function teardown(data) {
  const s = cacheStats();
  console.log(`\n  expires_at=${new Date(data.expiresAt).toISOString()}`
    + `\n  leituras no banco durante o teste inteiro: ${s.dbReads - data.before.dbReads}`
    + ` (redirects: ${s.redirects - data.before.redirects})`
    + `\n  confira no resumo: redirect_302_after_expiry e gone_410_before_expiry devem ser 0\n`);
}
