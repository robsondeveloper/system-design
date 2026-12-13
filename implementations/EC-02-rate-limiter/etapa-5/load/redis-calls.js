// Experimento 8: quantas idas ao Redis cada tipo de cliente custa. Rodado pelo redis-calls.sh,
// que zera e lê os contadores de comandos do próprio Redis (INFO commandstats) em volta de cada
// fase: a contagem vale igual para a Etapa 4 e para a Etapa 5, sem depender das métricas do gateway.
//
// Uma fase por execução (PHASE), cada uma com DURATION (padrão 30 s):
//   heavy    20 usuários lendo a 50 req/s cada (1.000 req/s), abaixo do limite de leitura;
//   light    1.000 req/s de leitura, cada uma de um entre 100 mil usuários (uma a cada ~100 s);
//   login    1 script tentando login a 200 req/s: bloqueado depois da 5ª;
//   abuser   1 script lendo a 1.000 req/s: acima do limite de leitura (10.000/min), mede também
//            quanto passa, exato na Etapa 4 e frouxo na Etapa 5.
//
// Sem fase de aquecimento: o que se conta são comandos, não milissegundos; o JIT não muda a conta.
import { Counter } from 'k6/metrics';
import { GATEWAY_URL, UPSTREAM_URL, login, readLink, seedLink, waitFor } from './lib/gateway.js';

const PHASE = __ENV.PHASE || 'heavy';
const DURATION = __ENV.DURATION || '30s';

const PHASES = {
  heavy: { rate: 1000, user: () => `heavy-${Math.floor(Math.random() * 20)}`, route: 'read' },
  light: { rate: 1000, user: () => `light-${Math.floor(Math.random() * 100000)}`, route: 'read' },
  login: { rate: 200, user: () => 'login-abuser', route: 'login' },
  abuser: { rate: 1000, user: () => 'read-abuser', route: 'read' },
};
const phase = PHASES[PHASE];

const allowed = new Counter('calls_allowed');
const rejected = new Counter('calls_rejected');
const other = new Counter('calls_other');

export const options = {
  scenarios: {
    load: {
      executor: 'constant-arrival-rate', rate: phase.rate, timeUnit: '1s', duration: DURATION,
      preAllocatedVUs: 50, maxVUs: 500,
    },
  },
};

export function setup() {
  waitFor(GATEWAY_URL);
  waitFor(UPSTREAM_URL);
  return { code: seedLink() };
}

export default function (data) {
  // Cada fase usa nomes próprios e únicos por execução: um balde gasto numa rodada não vaza
  // para a seguinte.
  const user = `${__ENV.RUN || 'r'}-${phase.user()}`;
  const res = phase.route === 'login' ? login(user) : readLink(user, data.code);
  if (res.status === 200 || res.status === 201) allowed.add(1);
  else if (res.status === 429) rejected.add(1);
  else other.add(1);
}

export function handleSummary(data) {
  const count = (name) => ((data.metrics[name] || {}).values || {}).count || 0;
  const total = count('calls_allowed') + count('calls_rejected') + count('calls_other');
  // Uma linha que o redis-calls.sh lê.
  return { stdout: `K6 phase=${PHASE} requests=${total} allowed=${count('calls_allowed')} rejected=${count('calls_rejected')} other=${count('calls_other')}\n` };
}
