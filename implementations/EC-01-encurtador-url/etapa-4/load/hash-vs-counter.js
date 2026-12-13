// Experimento 2 — hash vs contador: cria N links e mede os retries por faixa de tamanho da tabela.
//
// Comece sempre com a tabela vazia, porque o script conta o tamanho da tabela pelas próprias criações:
//   docker compose down -v
//   CODE_STRATEGY=hash HASH_LENGTH=4 docker compose up -d --build
//   docker compose run --rm k6 run /scripts/hash-vs-counter.js
//   docker compose down -v && docker compose up -d     # agora com o contador
//   docker compose run --rm k6 run /scripts/hash-vs-counter.js
//
// Um único VU, em sequência: a i-ésima criação encontra exatamente i links na tabela.
import exec from 'k6/execution';
import { createLink, readCounter, readLabel, waitForApp } from './lib/shortener.js';

const N = Number(__ENV.N || 100000);
const BUCKET = Number(__ENV.BUCKET || 10000);

export const options = {
  scenarios: {
    fill: { executor: 'shared-iterations', vus: 1, iterations: N, maxDuration: '60m' },
  },
};

// Estado do único VU, preservado entre iterações.
const runId = Date.now().toString(36);
const rows = [];
let retriesAtBucketStart = null;

export function setup() {
  waitForApp();
  return {
    strategy: readLabel('links_shortened_total', 'strategy'),
    retriesAtStart: readCounter('code_generation_retries_total'),
  };
}

export default function (data) {
  const i = exec.scenario.iterationInTest;
  if (retriesAtBucketStart === null) retriesAtBucketStart = data.retriesAtStart;

  // URLs sempre diferentes: com URL repetida o hash devolveria o link existente (deduplicação).
  createLink(`https://example.com/${runId}/item/${i}`);

  if ((i + 1) % BUCKET === 0 || i + 1 === N) {
    const retries = readCounter('code_generation_retries_total');
    const created = (i % BUCKET) + 1;
    rows.push({ from: i + 1 - created, to: i + 1, retries: retries - retriesAtBucketStart, created });
    retriesAtBucketStart = retries;
    console.log(`  ${i + 1} links criados`);
  }

  if (i + 1 === N) printTable(data.strategy);
}

function printTable(strategy) {
  const pad = (s, n) => String(s).padStart(n);
  const lines = [
    '',
    `  estratégia: ${strategy}`,
    `  ${pad('links na tabela', 17)}  ${pad('retries', 8)}  ${pad('retries/criação', 16)}`,
  ];
  let total = 0;
  for (const r of rows) {
    total += r.retries;
    const range = `${r.from / 1000}k–${r.to / 1000}k`;
    lines.push(`  ${pad(range, 17)}  ${pad(r.retries, 8)}  ${pad((100 * r.retries / r.created).toFixed(2) + '%', 16)}`);
  }
  lines.push(`  ${pad('total', 17)}  ${pad(total, 8)}`, '');
  console.log(lines.join('\n'));
}
