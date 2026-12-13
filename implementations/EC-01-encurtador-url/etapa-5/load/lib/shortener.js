// Funções comuns aos scripts de carga do EC-01.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';

// No compose o k6 fala com o load balancer (lb:8080); rodando k6 no host, use
// BASE_URL=http://localhost:10180.
export const BASE_URL = __ENV.BASE_URL || 'http://localhost:10180';

// De onde vêm as métricas. Desde a Etapa 4 há duas instâncias, e o /metrics pelo load balancer
// cairia numa delas ao acaso: os contadores são lidos de cada instância e somados. O compose
// passa INSTANCES=http://app1:8080,http://app2:8080. Para medir uma instância só:
//   docker compose run --rm -e BASE_URL=http://app1:8080 -e INSTANCES=http://app1:8080 k6 run ...
export const INSTANCES = (__ENV.INSTANCES || BASE_URL).split(',');

// O container do app não tem healthcheck (a imagem do JRE não traz curl), então quem
// espera o app subir é o script.
// Espera o load balancer e cada instância responderem.
export function waitForApp(timeoutSeconds = 90) {
  for (const base of new Set([BASE_URL, ...INSTANCES])) {
    let up = false;
    for (let i = 0; i < timeoutSeconds && !up; i++) {
      const res = http.get(`${base}/health`, { tags: { name: 'health' }, responseCallback: http.expectedStatuses(200, 502, 503) });
      up = res.status === 200;
      if (!up) sleep(1);
    }
    if (!up) fail(`${base}/health não respondeu em ${timeoutSeconds}s`);
  }
}

export function createLink(url) {
  const res = http.post(`${BASE_URL}/api/links`, JSON.stringify({ url }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'POST /api/links' },
  });
  if (!check(res, { 'criou o link (201)': (r) => r.status === 201 })) {
    fail(`POST /api/links devolveu ${res.status}: ${res.body}`);
  }
  return res.json('code');
}

// O /metrics de todas as instâncias, concatenado: sumCounter soma as séries iguais de todas.
// Uma instância fora (parada no experimento) fica de fora da soma, e os contadores dela
// recomeçam do zero quando ela volta: compare as somas só entre leituras com as mesmas instâncias.
function metricsText() {
  return INSTANCES.map((base) => {
    const res = http.get(`${base}/metrics`, { tags: { name: 'GET /metrics' }, timeout: '2s', responseCallback: http.expectedStatuses(200) });
    return res.status === 200 ? res.body : '';
  }).join('\n');
}

// Soma as séries de um contador do /metrics (formato texto do Prometheus) que têm todos os
// rótulos pedidos. Ex.: readCounter('db_reads_total'), readCounter('cache_requests_total', 'layer="redis"').
export function readCounter(name, ...labels) {
  return sumCounter(metricsText(), name, labels);
}

function sumCounter(text, name, labels) {
  let total = 0;
  for (const line of text.split('\n')) {
    if ((line.startsWith(`${name}{`) || line.startsWith(`${name} `)) && labels.every((l) => line.includes(l))) {
      total += parseFloat(line.substring(line.lastIndexOf(' ') + 1));
    }
  }
  return total;
}

// Contadores do caminho de leitura (Etapa 3), lidos num único GET /metrics.
export function cacheStats() {
  const text = metricsText();
  const c = (name, ...labels) => sumCounter(text, name, labels);
  return {
    redirects: c('redirects_total'),
    dbReads: c('db_reads_total', 'query="redirect"'),
    localHits: c('cache_requests_total', 'layer="local"', 'result="hit"'),
    redisHits: c('cache_requests_total', 'layer="redis"', 'result="hit"'),
    redisMisses: c('cache_requests_total', 'layer="redis"', 'result="miss"'),
    redisErrors: c('cache_requests_total', 'layer="redis"', 'result="error"'),
    redisWriteErrors: c('cache_writes_total', 'result="error"'),
    coalesced: c('cache_coalesced_total'),
  };
}

// Diferença entre duas leituras de cacheStats(), em texto para o resumo do k6.
export function describeCacheDelta(before, after) {
  const d = {};
  for (const k of Object.keys(after)) d[k] = after[k] - before[k];
  return `${d.redirects} redirects → ${d.dbReads} leituras no banco (${(d.dbReads / d.redirects).toFixed(3)} por redirect)\n`
    + `  LRU local: ${d.localHits} hits | Redis: ${d.redisHits} hits, ${d.redisMisses} misses, ${d.redisErrors} erros`
    + ` | SET recusados: ${d.redisWriteErrors} | esperaram outra carga: ${d.coalesced}`;
}

// Configuração do cache ativa no app, para o resumo dizer o que foi medido.
export function cacheConfig() {
  const text = metricsText();
  const label = (l) => (text.match(new RegExp(`^shortener_config\\{[^}]*${l}="([^"]*)"`, 'm')) || [])[1] || '?';
  return `local_cache_size=${label('local_cache_size')} redis_cache=${label('redis_cache')} coalesce=${label('coalesce')}`;
}

// Valor de um rótulo na primeira série de uma métrica. Ex.: readLabel('links_shortened_total', 'strategy').
export function readLabel(name, label) {
  const match = metricsText().match(new RegExp(`^${name}\\{[^}]*${label}="([^"]*)"`, 'm'));
  return match ? match[1] : '?';
}

export const ALPHABET = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';

// 62^7: quantos códigos de 7 caracteres existem. É o módulo do embaralhamento.
export const CODE_SPACE = 62 ** 7;

// Resto sempre positivo: em JavaScript, -1 % 5 é -1.
export function mod(n, m) {
  return ((n % m) + m) % m;
}

export function base62Decode(code) {
  let n = 0;
  for (const c of code) n = n * 62 + ALPHABET.indexOf(c);
  return n; // 62^7 < 2^53: cabe num number do JavaScript sem perder precisão
}

// Igual ao Base62.encode(n, width) do app: completa com '0' à esquerda.
export function base62EncodePadded(n, width) {
  return base62Encode(n).padStart(width, '0');
}

export function base62Encode(n) {
  if (n === 0) return '0';
  let s = '';
  while (n > 0) {
    s = ALPHABET[n % 62] + s;
    n = Math.floor(n / 62);
  }
  return s;
}

// Etapa 5: cria um link com expiração (ISO-8601) e devolve o código.
export function createExpiringLink(url, expiresAt) {
  const res = http.post(`${BASE_URL}/api/links`, JSON.stringify({ url, expires_at: expiresAt }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'POST /api/links' },
  });
  if (!check(res, { 'criou o link (201)': (r) => r.status === 201 })) {
    fail(`POST /api/links devolveu ${res.status}: ${res.body}`);
  }
  return res.json('code');
}

// Etapa 5: o GET /api/links/{code}/stats, em JSON.
export function linkStats(code) {
  const res = http.get(`${BASE_URL}/api/links/${code}/stats`, { tags: { name: 'GET stats' } });
  if (res.status !== 200) fail(`stats de ${code} devolveu ${res.status}`);
  return res.json();
}

// Contadores da contagem de cliques (Etapa 5), somados entre as instâncias.
export function clickStats() {
  const text = metricsText();
  const c = (name, ...labels) => sumCounter(text, name, labels);
  return {
    found: c('redirects_total', 'result="found"'),
    recorded: c('clicks_recorded_total'),
    lost: c('clicks_lost_total'),
    persisted: c('clicks_persisted_total'),
    clickWrites: c('db_writes_total', 'query="clicks"'),
    dbReads: c('db_reads_total', 'query="redirect"'),
  };
}
