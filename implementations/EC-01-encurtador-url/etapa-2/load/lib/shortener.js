// Funções comuns aos scripts de carga do EC-01.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';

// No compose o k6 fala com app:8080; rodando k6 no host, use BASE_URL=http://localhost:10180.
export const BASE_URL = __ENV.BASE_URL || 'http://localhost:10180';

// O container do app não tem healthcheck (a imagem do JRE não traz curl), então quem
// espera o app subir é o script.
export function waitForApp(timeoutSeconds = 90) {
  for (let i = 0; i < timeoutSeconds; i++) {
    const res = http.get(`${BASE_URL}/health`, { tags: { name: 'health' }, responseCallback: http.expectedStatuses(200, 503) });
    if (res.status === 200) return;
    sleep(1);
  }
  fail(`o app não respondeu em ${BASE_URL}/health em ${timeoutSeconds}s`);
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

function metricsText() {
  return http.get(`${BASE_URL}/metrics`, { tags: { name: 'GET /metrics' } }).body;
}

// Soma todas as séries de um contador do /metrics (formato texto do Prometheus),
// quaisquer que sejam os rótulos. Ex.: readCounter('db_reads_total').
export function readCounter(name) {
  let total = 0;
  for (const line of metricsText().split('\n')) {
    if (line.startsWith(`${name}{`) || line.startsWith(`${name} `)) {
      total += parseFloat(line.substring(line.lastIndexOf(' ') + 1));
    }
  }
  return total;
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
