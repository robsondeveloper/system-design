// Funções comuns aos scripts de carga do EC-02.
import http from 'k6/http';
import { fail, sleep } from 'k6';

// A entrada do sistema é o load balancer. No compose o k6 fala com lb:80; rodando k6 no host,
// use GATEWAY_URL=http://localhost:10280.
export const GATEWAY_URL = __ENV.GATEWAY_URL || 'http://localhost:10280';
// Cada gateway, direto, para ler o /metrics de cada um (pelo nginx cairia num qualquer).
// Só funciona de dentro da rede do compose.
export const GATEWAY_NODES = (__ENV.GATEWAY_NODES || 'http://gateway-1:8080,http://gateway-2:8080,http://gateway-3:8080').split(',');
// O upstream não tem porta no host: o UPSTREAM_URL só funciona de dentro da rede do compose.
export const UPSTREAM_URL = __ENV.UPSTREAM_URL || 'http://upstream:8080';

// Os containers não têm healthcheck (a imagem do JRE não traz curl): quem espera é o script.
export function waitFor(baseUrl, timeoutSeconds = 90) {
  for (let i = 0; i < timeoutSeconds; i++) {
    const res = http.get(`${baseUrl}/health`, { tags: { name: 'health' }, responseCallback: http.expectedStatuses(200, 503) });
    if (res.status === 200) return;
    sleep(1);
  }
  fail(`${baseUrl}/health não respondeu em ${timeoutSeconds}s`);
}

// Soma todas as séries de um contador do /metrics (formato texto do Prometheus),
// quaisquer que sejam os rótulos. Com label, só as séries que o contêm (ex.: 'decision="rejected"').
export function readCounter(baseUrl, name, label) {
  const body = http.get(`${baseUrl}/metrics`, { tags: { name: 'GET /metrics' } }).body;
  let total = 0;
  for (const line of body.split('\n')) {
    if ((line.startsWith(`${name}{`) || line.startsWith(`${name} `)) && (!label || line.includes(label))) {
      total += parseFloat(line.substring(line.lastIndexOf(' ') + 1));
    }
  }
  return total;
}

// Limite configurado no gateway, lido do header de uma requisição de um cliente descartável.
// Devolve também o X-RateLimit-Reset: o fim da janela atual no relógio do gateway.
export function probe() {
  const res = http.get(`${GATEWAY_URL}/api/links/probe`, {
    headers: { 'X-User-Id': `probe-${Date.now()}-${Math.random()}` },
    tags: { name: 'probe' },
  });
  return {
    limit: Number(res.headers['X-Ratelimit-Limit']),
    resetMs: Number(res.headers['X-Ratelimit-Reset']) * 1000,
  };
}

export function sleepUntil(epochMs) {
  const ms = epochMs - Date.now();
  if (ms > 0) sleep(ms / 1000);
}

export function nowLabel() {
  const d = new Date();
  return `${String(d.getUTCSeconds()).padStart(2, '0')}.${String(d.getUTCMilliseconds()).padStart(3, '0')}s`;
}

// Algoritmo em uso no gateway, lido do rótulo das métricas (fixed-window | sliding-log | token-bucket).
export function algorithm() {
  return label('algorithm');
}

// Onde fica o estado: memory | redis-naive | redis-lua.
export function store() {
  return label('store');
}

function label(name) {
  const body = http.get(`${GATEWAY_URL}/metrics`, { tags: { name: 'GET /metrics' } }).body;
  const match = body.match(new RegExp(`^ratelimit_decisions_total\\{[^}]*${name}="([^"]+)"`, 'm'));
  return match ? match[1] : '?';
}

// Permitidas por gateway, lidas do /metrics de cada um.
export function allowedPerNode() {
  return GATEWAY_NODES.map((url) => readCounter(url, 'ratelimit_decisions_total', 'decision="allowed"'));
}
