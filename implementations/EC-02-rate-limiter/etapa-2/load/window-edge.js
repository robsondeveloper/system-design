// Experimento 2 — borda da janela, para cada algoritmo.
//
//   RATE_LIMIT=10 ALGORITHM=fixed-window docker compose up -d
//   RATE_LIMIT=10 ALGORITHM=sliding-log  docker compose up -d
//   RATE_LIMIT=10 ALGORITHM=token-bucket docker compose up -d                 # capacidade 10
//   RATE_LIMIT=10 ALGORITHM=token-bucket TB_CAPACITY=20 docker compose up -d  # capacidade 20
//   docker compose run --rm k6 run /scripts/window-edge.js
//
// Duas rodadas de 20 requisições, cada uma com um cliente novo:
//   - meio do minuto: 20 seguidas no segundo ~30;
//   - borda: 10 no segundo 59 e 10 no segundo 00.
// Esperado: fixed window 10 e 20; sliding log 10 e 10; token bucket min(20, capacidade) nas
// duas, porque a rajada é a do balde e não depende de onde caiu a virada.
// O relógio de referência é o do gateway (X-RateLimit-Reset de um fixed window, ou o minuto do
// relógio nos outros, que dá no mesmo: os containers dividem o relógio do Docker).
// Leva até 2 minutos, porque espera os segundos certos.
import http from 'k6/http';
import { check, fail } from 'k6';
import { GATEWAY_URL, algorithm, nowLabel, probe, sleepUntil, waitFor } from './lib/gateway.js';

export const options = { vus: 1, iterations: 1 };

export function setup() {
  waitFor(GATEWAY_URL);
  const { limit } = probe();
  const alg = algorithm();
  if (alg !== 'token-bucket' && limit !== 10) fail('o experimento espera RATE_LIMIT=10');
  return { alg, limit };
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

// Fim do minuto corrente do relógio (o mesmo do gateway: os containers dividem o relógio).
const nextMinute = () => Math.ceil((Date.now() + 1) / 60_000) * 60_000;

export default function (data) {
  console.log(`\n  algoritmo: ${data.alg}, limite/capacidade: ${data.limit}`);

  // Meio do minuto: espera o segundo 30 do minuto atual ou do próximo.
  let end = nextMinute();
  if (end - Date.now() < 30_000) end += 60_000;
  sleepUntil(end - 30_000);
  console.log(`  meio do minuto: início às ${nowLabel()}`);
  const middle = report('meio do minuto', send(`edge-middle-${Date.now()}`, 20));

  // Borda: 10 a 700 ms do fim do minuto, 10 logo depois da virada.
  end = nextMinute();
  const user = `edge-border-${Date.now()}`;
  sleepUntil(end - 700);
  console.log(`  borda: primeiro lote às ${nowLabel()}`);
  const before = send(user, 10);
  sleepUntil(end + 100);
  console.log(`  borda: segundo lote às ${nowLabel()}`);
  const after = send(user, 10);
  const border = report('borda da janela', before.concat(after));

  const expected = {
    'fixed-window': [10, 20],
    'sliding-log': [10, 10],
    'token-bucket': [Math.min(20, data.limit), Math.min(20, data.limit)],
  }[data.alg];
  check(null, {
    [`meio do minuto: passam ${expected[0]}`]: () => middle === expected[0],
    [`borda: passam ${expected[1]}`]: () => border === expected[1],
  });
}
