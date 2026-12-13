// Experimento 2 — borda da janela.
//
//   RATE_LIMIT=10 docker compose up -d
//   docker compose run --rm k6 run /scripts/window-edge.js
//
// Duas rodadas de 20 requisições, cada uma com um cliente novo:
//   - meio do minuto: 20 seguidas no segundo ~30 → passam 10, como esperado;
//   - borda: 10 no segundo 59 e 10 no segundo 00 → passam 20 em ~1 s, o dobro do limite.
// O relógio de referência é o do gateway (X-RateLimit-Reset), não o do k6.
// Leva até 2 minutos, porque espera os segundos certos.
import http from 'k6/http';
import { check, fail } from 'k6';
import { GATEWAY_URL, nowLabel, probe, sleepUntil, waitFor } from './lib/gateway.js';

export const options = { vus: 1, iterations: 1 };

export function setup() {
  waitFor(GATEWAY_URL);
  if (probe().limit !== 10) fail('o experimento espera RATE_LIMIT=10');
}

function send(user, n) {
  const results = [];
  for (let i = 0; i < n; i++) {
    const res = http.get(`${GATEWAY_URL}/api/links/abc`, {
      headers: { 'X-User-Id': user },
      tags: { name: 'GET /api/links/{code}' },
      responseCallback: http.expectedStatuses(404, 429),
    });
    results.push({ at: Date.now(), allowed: res.status !== 429 });
  }
  return results;
}

function report(label, results) {
  const allowed = results.filter((r) => r.allowed);
  const span = allowed.length ? allowed[allowed.length - 1].at - allowed[0].at : 0;
  console.log(`  ${label}: ${allowed.length} de ${results.length} passaram, entre a primeira e a última permitida: ${span} ms`);
  return allowed.length;
}

export default function () {
  // Meio do minuto: espera o segundo 30 da janela atual ou da próxima.
  let { resetMs } = probe();
  if (resetMs - Date.now() < 30_000) resetMs += 60_000;
  sleepUntil(resetMs - 30_000);
  console.log(`\n  meio do minuto: início às ${nowLabel()}`);
  const middle = report('meio do minuto', send(`edge-middle-${Date.now()}`, 20));

  // Borda: 10 a 700 ms do fim da janela, 10 logo depois da virada.
  ({ resetMs } = probe());
  const user = `edge-border-${Date.now()}`;
  sleepUntil(resetMs - 700);
  console.log(`  borda: primeiro lote às ${nowLabel()}`);
  const before = send(user, 10);
  sleepUntil(resetMs + 100);
  console.log(`  borda: segundo lote às ${nowLabel()}`);
  const after = send(user, 10);
  const border = report('borda da janela', before.concat(after));

  check(null, {
    'meio do minuto: passam 10': () => middle === 10,
    'borda: passam 20 (o defeito do fixed window)': () => border === 20,
  });
}
