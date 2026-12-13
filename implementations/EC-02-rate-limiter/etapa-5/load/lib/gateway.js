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

const JSON_HEADERS = { 'Content-Type': 'application/json' };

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
// quaisquer que sejam os rótulos. Com labels, só as séries que contêm todos eles.
export function readCounter(baseUrl, name, ...labels) {
  const res = http.get(`${baseUrl}/metrics`, { tags: { name: 'GET /metrics' } });
  if (res.status !== 200) return NaN;
  let total = 0;
  for (const line of res.body.split('\n')) {
    if ((line.startsWith(`${name}{`) || line.startsWith(`${name} `)) && labels.every((l) => line.includes(l))) {
      total += parseFloat(line.substring(line.lastIndexOf(' ') + 1));
    }
  }
  return total;
}

// O mesmo contador somado nos três gateways.
export function sumNodes(name, ...labels) {
  return GATEWAY_NODES.reduce((acc, url) => acc + readCounter(url, name, ...labels), 0);
}

// As três rotas do upstream, pelo gateway. O status esperado inclui 429 e 503: são respostas do
// limiter, não falhas do teste.
const EXPECTED = http.expectedStatuses(200, 201, 404, 429, 503);

export function login(user, tags = {}) {
  return http.post(`${GATEWAY_URL}/api/login`, JSON.stringify({ username: user, password: 'senha' }), {
    headers: { ...JSON_HEADERS, 'X-User-Id': user }, tags: { name: 'POST /api/login', ...tags }, responseCallback: EXPECTED,
  });
}

export function createLink(user, tags = {}) {
  return http.post(`${GATEWAY_URL}/api/links`, JSON.stringify({ url: 'https://example.com' }), {
    headers: { ...JSON_HEADERS, 'X-User-Id': user }, tags: { name: 'POST /api/links', ...tags }, responseCallback: EXPECTED,
  });
}

export function readLink(user, code, tags = {}) {
  return http.get(`${GATEWAY_URL}/api/links/${code}`, {
    headers: { 'X-User-Id': user }, tags: { name: 'GET /api/links/{code}', ...tags }, responseCallback: EXPECTED,
  });
}

// Um link que existe no upstream, criado direto nele (sem gastar limite de ninguém).
export function seedLink() {
  const res = http.post(`${UPSTREAM_URL}/api/links`, JSON.stringify({ url: 'https://example.com' }), { headers: JSON_HEADERS });
  return res.json('code');
}
