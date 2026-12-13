// RF-06: regras por rota. Um mesmo cliente manda, em sequência:
//   10 logins, 150 criações de link e 1.000 leituras.
//
//   docker compose up -d --build
//   docker compose run --rm k6 run /scripts/per-route-rules.js
//
// Com as regras do rules.yml (login 5/min, criar 100/min, ler 10.000/min), cada rota tem o seu
// balde: passam 5 logins, 100 criações e as 1.000 leituras, em qualquer ordem.
//
// Contra a Etapa 3 (limite único de 100/min por cliente, um balde para tudo), o mesmo script
// mostra os dois defeitos: o login aceita as 10 tentativas (e aceitaria 100 por minuto), e
// depois das criações o cliente não consegue mais ler nada.
//   docker run --rm --network ec02-etapa3_default -e GATEWAY_URL=http://lb:80 \
//     -v "$PWD/load:/scripts:ro" grafana/k6:2.4.0 run /scripts/per-route-rules.js
import { check } from 'k6';
import { GATEWAY_URL, createLink, login, readLink, seedLink, waitFor } from './lib/gateway.js';

export const options = { vus: 1, iterations: 1 };

const PLAN = [
  { route: 'POST /api/login', n: Number(__ENV.LOGINS || 10), send: (u) => login(u) },
  { route: 'POST /api/links', n: Number(__ENV.CREATES || 150), send: (u) => createLink(u) },
  { route: 'GET /api/links/{code}', n: Number(__ENV.READS || 1000), send: (u, code) => readLink(u, code) },
];

export function setup() {
  waitFor(GATEWAY_URL);
  return { code: seedLink() };
}

export default function (data) {
  const user = `rules-${Date.now()}`;
  console.log(`\n  cliente ${user}`);
  const passed = {};
  for (const step of PLAN) {
    let ok = 0;
    let firstRejected = null;
    let retryAfter = null;
    let rule = null;
    for (let i = 1; i <= step.n; i++) {
      const res = step.send(user, data.code);
      rule = rule || res.headers['X-Ratelimit-Rule'] || '(sem regra: Etapa 3)';
      if (res.status === 429) {
        if (firstRejected === null) {
          firstRejected = i;
          retryAfter = res.headers['Retry-After'];
        }
      } else {
        ok++;
      }
    }
    passed[step.route] = ok;
    console.log(`  ${step.route.padEnd(22)} regra=${rule.padEnd(20)} enviadas=${String(step.n).padStart(4)}  passaram=${String(ok).padStart(4)}` +
      (firstRejected ? `  primeiro 429 na #${firstRejected} (Retry-After ${retryAfter})` : ''));
  }
  // Os checks descrevem a Etapa 4; contra a Etapa 3 eles falham, e é esse o antes/depois.
  check(passed, {
    'login: só 5 tentativas passam': (p) => p['POST /api/login'] === 5,
    'criar link: 100 passam': (p) => p['POST /api/links'] === 100,
    'ler link: todas passam': (p) => p['GET /api/links/{code}'] === PLAN[2].n,
  });
}
