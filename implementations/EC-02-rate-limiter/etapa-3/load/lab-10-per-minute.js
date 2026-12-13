// Experimento 1 — lab do curso: limite de 10/min; a 11ª requisição recebe 429.
// Vale para os três algoritmos (ALGORITHM=fixed-window | sliding-log | token-bucket).
//
//   RATE_LIMIT=10 docker compose up -d
//   docker compose run --rm k6 run /scripts/lab-10-per-minute.js
//
// Um cliente manda 11 requisições seguidas. Faz o mesmo para um cliente logado (X-User-Id)
// e para um anônimo (contado pelo IP do container do k6). No fim, compara o que o k6 mandou
// com o que chegou ao upstream. O 404 das permitidas é a resposta do upstream (o link "abc"
// não existe): o que interessa é que ela veio dele, e não do gateway.
import http from 'k6/http';
import { check, fail } from 'k6';
import { GATEWAY_URL, UPSTREAM_URL, probe, readCounter, sleepUntil, waitFor } from './lib/gateway.js';

export const options = { vus: 1, iterations: 1 };

export function setup() {
  waitFor(GATEWAY_URL);
  waitFor(UPSTREAM_URL);
  const { limit } = probe();
  if (limit !== 10) fail(`o lab espera RATE_LIMIT=10 e o gateway está com ${limit}`);
}

function burst(label, headers) {
  // As 11 precisam cair na mesma janela: com menos de 3 s sobrando, espera a próxima.
  const { resetMs } = probe();
  if (resetMs - Date.now() < 3_000) sleepUntil(resetMs + 200);
  console.log(`\n  ${label}`);
  const hitsBefore = readCounter(UPSTREAM_URL, 'upstream_requests_total');
  for (let i = 1; i <= 11; i++) {
    const res = http.get(`${GATEWAY_URL}/api/links/abc`, { headers, tags: { name: 'GET /api/links/{code}' }, responseCallback: http.expectedStatuses(404, 429) });
    const h = res.headers;
    console.log(`  #${String(i).padStart(2)} → ${res.status}  remaining=${h['X-Ratelimit-Remaining']}  reset=${h['X-Ratelimit-Reset']}` +
      (res.status === 429 ? `  Retry-After=${h['Retry-After']}` : ''));
    check(res, { [`${label}: até a 10ª passa, a 11ª é 429`]: (r) => (i <= 10 ? r.status !== 429 : r.status === 429) });
  }
  const hits = readCounter(UPSTREAM_URL, 'upstream_requests_total') - hitsBefore;
  console.log(`  enviadas: 11, chegaram ao upstream: ${hits}`);
}

export default function () {
  burst('logado (X-User-Id)', { 'X-User-Id': `lab-${Date.now()}` });
  burst('anônimo (por IP)', {});
}
