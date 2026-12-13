// Etapa 5, experimento 2 — quanto tempo um link desativado continua redirecionando?
//
// Para cada tentativa: cria um link, clica nele em cada instância (agora está no LRU local das
// duas e no Redis), desativa pela app1 e clica na app2 a cada 5 ms até ela devolver 410.
//
//   docker compose up -d                                  # com o aviso pelo pub/sub (padrão)
//   BROADCAST_INVALIDATION=false docker compose up -d     # sem aviso: só o local-ttl (30 s)
//   docker compose run --rm k6 run /scripts/disable-propagation.js
//
// Sem aviso, cada tentativa espera até o local-ttl: use TRIALS=3 e, se quiser, LOCAL_CACHE_TTL=10s.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { BASE_URL, createLink, waitForApp } from './lib/shortener.js';

const TRIALS = Number(__ENV.TRIALS || 20);
const APP1 = __ENV.APP1 || 'http://app1:8080';
const APP2 = __ENV.APP2 || 'http://app2:8080';

export const options = {
  scenarios: { trials: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '30m' } },
  setupTimeout: '120s',
};

export function setup() {
  waitForApp();
}

const get = (base, code) => http.get(`${base}/${code}`, { redirects: 0, tags: { name: 'GET /{code}' } }).status;

export default function () {
  const stale = [];
  for (let t = 0; t < TRIALS; t++) {
    const code = createLink(`https://example.com/scam/${Date.now()}/${t}`);
    for (const base of [APP1, APP2]) {
      if (get(base, code) !== 302 || get(base, code) !== 302) fail(`${base}/${code} não redirecionou`);
    }
    const del = http.del(`${APP1}/api/links/${code}`, null, { tags: { name: 'DELETE' } });
    check(del, { 'DELETE 204': (r) => r.status === 204 });
    const start = Date.now();
    let redirectsAfterDelete = 0;
    while (get(APP2, code) === 302) {
      redirectsAfterDelete++;
      sleep(0.005);
    }
    stale.push({ ms: Date.now() - start, redirects: redirectsAfterDelete });
    // A app1, que recebeu o DELETE, para na hora.
    check(null, { 'app1 devolve 410 logo depois do DELETE': () => get(APP1, code) === 410 });
  }
  const ms = stale.map((s) => s.ms).sort((a, b) => a - b);
  const pct = (p) => ms[Math.min(ms.length - 1, Math.floor((p / 100) * ms.length))];
  console.log(`\n  ${TRIALS} desativações: ${APP2} continuou redirecionando por`
    + ` p50=${pct(50)} ms, p99=${pct(99)} ms, máx=${ms[ms.length - 1]} ms`
    + `\n  cliques em ${APP2} que ainda redirecionaram depois do DELETE: ${stale.map((s) => s.redirects).join(', ')}\n`);
}
