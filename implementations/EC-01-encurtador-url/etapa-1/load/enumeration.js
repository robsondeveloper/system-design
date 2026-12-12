// Experimento 3 — enumeração: com o contador sequencial, o código do vizinho é o meu código − 1.
//
//   docker compose run --rm k6 run /scripts/enumeration.js
//
// "Outros usuários" criam VICTIMS links que deveriam ser privados. O atacante cria o próprio
// link, decodifica o código, subtrai 1, 2, 3... e tenta cada código vizinho.
// Etapa 1: encontra todos. Etapa 2 (código embaralhado): não deve encontrar nenhum.
import http from 'k6/http';
import { BASE_URL, base62Decode, base62Encode, createLink, waitForApp } from './lib/shortener.js';

const VICTIMS = Number(__ENV.VICTIMS || 50);

export const options = { vus: 1, iterations: 1 };

export function setup() {
  waitForApp();
}

export default function () {
  for (let k = 0; k < VICTIMS; k++) {
    createLink(`https://docs.example.com/private/${Math.random().toString(36).slice(2)}`);
  }

  const mine = createLink('https://example.com/attacker');
  const n = base62Decode(mine);
  console.log(`\n  meu código: ${mine} → número ${n}`);

  let found = 0;
  let tried = 0;
  for (let k = 1; k <= VICTIMS && n - k >= 0; k++) {
    tried++;
    const guess = base62Encode(n - k);
    const res = http.get(`${BASE_URL}/${guess}`, { redirects: 0, tags: { name: 'GET /{guess}' } });
    if (res.status === 302) {
      found++;
      if (found <= 3) console.log(`  ${guess} → ${res.headers.Location}`);
    }
  }
  console.log(`  códigos vizinhos testados: ${tried}; links de outros usuários encontrados: ${found}\n`);
}
