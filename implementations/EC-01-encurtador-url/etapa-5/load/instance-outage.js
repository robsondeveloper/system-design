// Etapa 4 — uma instância do app cai (ou reinicia) no meio da carga.
// Rode pelo instance-outage.sh, que mexe nas instâncias nos momentos certos:
//
//   load/instance-outage.sh stop      # app1 desligada no "during", religada no "after"
//   load/instance-outage.sh kill      # app1 morta com SIGKILL (sem graceful shutdown), religada no "after"
//   load/instance-outage.sh restart   # app1 reinicia no início do "during", app2 no início do "after"
//
// Duas cargas ao mesmo tempo, a taxas constantes, em quatro fases de PHASE segundos:
//   - redirects espalhados por LINKS códigos (RATE/s);
//   - criações de links (CREATE_RATE/s). É o critério de aceite: reiniciar uma instância não
//     pode gerar código repetido. O instance-outage.sh confere no banco no final.
//   warmup (descartado) → before → during (instância fora) → after
//
//   BASE_URL=http://app1:8080 INSTANCES=http://app1:8080 (sem load balancer, uma instância só) é
//   o "antes" da etapa: com a instância fora, não sobra ninguém para atender.
import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';
import { BASE_URL, readCounter, waitForApp } from './lib/shortener.js';

const LINKS = Number(__ENV.LINKS || 2000);
const RATE = Number(__ENV.RATE || 2000);
const CREATE_RATE = Number(__ENV.CREATE_RATE || 50);
const PHASE = Number(__ENV.PHASE || 30);
const PHASES = ['warmup', 'before', 'during', 'after'];

const scenarios = {};
const thresholds = {};
PHASES.forEach((phase, i) => {
  const common = { executor: 'constant-arrival-rate', timeUnit: '1s', duration: `${PHASE}s`, startTime: `${i * PHASE}s` };
  scenarios[`${phase}_get`] = { ...common, rate: RATE, preAllocatedVUs: 100, maxVUs: 1000, exec: 'redirect' };
  scenarios[`${phase}_post`] = { ...common, rate: CREATE_RATE, preAllocatedVUs: 20, maxVUs: 200, exec: 'create' };
  if (phase !== 'warmup') {
    for (const kind of ['get', 'post']) {
      thresholds[`http_req_duration{scenario:${phase}_${kind}}`] = ['p(99)>=0'];
      thresholds[`http_req_failed{scenario:${phase}_${kind}}`] = ['rate>=0'];
      thresholds[`http_reqs{scenario:${phase}_${kind}}`] = ['count>=0'];
    }
  }
});

export const options = { scenarios, thresholds, summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'] };

export function setup() {
  // No setup, não no topo do arquivo: o topo roda em cada VU, e cada uma teria um runId diferente.
  const runId = Date.now().toString(36);
  waitForApp();
  const codes = [];
  for (let i = 0; i < LINKS; i += 100) {
    const batch = [];
    for (let j = i; j < Math.min(i + 100, LINKS); j++) {
      batch.push(['POST', `${BASE_URL}/api/links`, JSON.stringify({ url: `https://example.com/outage/${runId}/${j}` }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: 'POST /api/links' } }]);
    }
    for (const res of http.batch(batch)) {
      if (res.status !== 201) throw new Error(`POST /api/links devolveu ${res.status}`);
      codes.push(res.json('code'));
    }
  }
  // O instance-outage.sh espera esta linha para começar a contar o tempo das fases.
  console.log(`FASES COMEÇAM AGORA: ${PHASE}s cada, ${RATE} redirects/s, ${CREATE_RATE} criações/s, run=${runId}`);
  return { codes, runId };
}

export function redirect(data) {
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE_URL}/${code}`, { redirects: 0, tags: { name: 'GET /{code}' } });
  check(res, { 'redirect 302': (r) => r.status === 302 });
}

export function create(data) {
  // O prefixo com o runId deixa o instance-outage.sh contar no banco os links deste teste.
  const url = `https://example.com/outage-create/${data.runId}/${exec.scenario.name}/${exec.vu.idInTest}-${exec.vu.iterationInInstance}`;
  const res = http.post(`${BASE_URL}/api/links`, JSON.stringify({ url }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'POST /api/links' },
  });
  check(res, { 'criou o link (201)': (r) => r.status === 201 });
}

export function teardown() {
  // Só as instâncias vivas, e os contadores de quem reiniciou recomeçaram do zero.
  console.log(`\n  retries (desde a última subida de cada instância): ${readCounter('code_generation_retries_total')}`
    + ` | blocos reservados: ${readCounter('id_block_reservations_total')}\n`);
}
