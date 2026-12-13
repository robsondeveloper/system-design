// Experimento 3 — enumeração: o atacante tenta achar os links de outros usuários a partir do seu.
//
//   docker compose run --rm k6 run /scripts/enumeration.js
//   SCRAMBLER=affine docker compose up -d     # depois roda o script de novo
//   SCRAMBLER=none docker compose up -d       # o "antes": códigos sequenciais, como na Etapa 1
//
// "Outros usuários" criam VICTIMS links que deveriam ser privados. Logo depois o atacante cria
// dois links seus, em sequência, e tenta dois ataques:
//   1. trivial: decodifica o próprio código e subtrai 1, 2, 3... (o ataque da Etapa 1);
//   2. diferencial: calcula o passo entre os seus dois códigos, Δ = c2 − c1 (mod 62⁷), e tenta
//      c1 − Δ, c1 − 2Δ... Com códigos sequenciais Δ = 1; com o afim, Δ = P, o segredo.
// Esperado: none acha tudo nos dois; affine acha 0 no trivial e tudo no diferencial;
// feistel acha 0 nos dois.
import http from 'k6/http';
import {
  BASE_URL, CODE_SPACE, base62Decode, base62EncodePadded, createLink, mod, readLabel, waitForApp,
} from './lib/shortener.js';

const VICTIMS = Number(__ENV.VICTIMS || 50);

export const options = { vus: 1, iterations: 1 };

export function setup() {
  waitForApp();
}

export default function () {
  for (let k = 0; k < VICTIMS; k++) {
    createLink(`https://docs.example.com/private/${Math.random().toString(36).slice(2)}`);
  }

  const c1 = createLink('https://example.com/attacker/1');
  const c2 = createLink('https://example.com/attacker/2');
  const n1 = base62Decode(c1);
  const step = mod(base62Decode(c2) - n1, CODE_SPACE);

  console.log(`\n  embaralhamento: ${readLabel('shortener_config', 'scrambler')}`);
  console.log(`  meus códigos: ${c1} e ${c2} → passo Δ = ${step}`);
  const trivial = attack('trivial (meu − k)', c1.length, (k) => n1 - k);
  const differential = attack('diferencial (meu − k·Δ)', c1.length, (k) => n1 - k * step);
  console.log(`\n  links de outros usuários encontrados: trivial ${trivial}/${VICTIMS}, diferencial ${differential}/${VICTIMS}\n`);
}

function attack(name, width, guessNumber) {
  let found = 0;
  const examples = [];
  for (let k = 1; k <= VICTIMS; k++) {
    // k·Δ < 50 × 62⁷ < 2^53: a conta continua exata num number do JavaScript.
    const guess = base62EncodePadded(mod(guessNumber(k), CODE_SPACE), width);
    const res = http.get(`${BASE_URL}/${guess}`, { redirects: 0, tags: { name: 'GET /{guess}' } });
    if (res.status === 302) {
      found++;
      if (examples.length < 2) examples.push(`${guess} → ${res.headers.Location}`);
    }
  }
  console.log(`  ataque ${name}: ${found} de ${VICTIMS}${examples.length ? ', ex.: ' + examples.join(', ') : ''}`);
  return found;
}
