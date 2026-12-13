-- Token bucket no Redis: hash { tokens, last_refill } por cliente. Ler, reabastecer, gastar e
-- gravar acontecem num passo só. É a correção da race do modo ingênuo da Etapa 3, em que dois
-- gateways leem as mesmas fichas, cada um gasta uma, e o segundo SET apaga o gasto do primeiro.
-- Igual ao da Etapa 4. Usado pelas regras com sync: every-request; as periodic usam o
-- token_bucket_sync.lua, que desconta em lote.
--
-- KEYS[1]  rl:tb:{regra}:{cliente}
-- ARGV[1]  capacidade (rajada máxima)
-- ARGV[2]  fichas por ms (taxa sustentada)
-- ARGV[3]  agora (ms)
--
-- Devolve {permitida (0/1), restantes, cheio_em_ms, próxima_permitida_em_ms}.
local capacity = tonumber(ARGV[1])
local rate = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
-- Tolerância: somas de frações de ficha dão 0,99999999 em vez de 1.
local EPSILON = 1e-9

local function millis_to_gain(tokens)
  return math.ceil(tokens / rate - 1e-6)
end

local state = redis.call('HMGET', KEYS[1], 'tokens', 'last_refill')
local tokens
local last_refill = now
if state[1] then
  -- Refill preguiçoso: as fichas que entraram desde a última requisição, sem timer nenhum.
  local previous = tonumber(state[2])
  local elapsed = math.max(0, now - previous)
  tokens = math.min(capacity, tonumber(state[1]) + elapsed * rate)
  -- O last_refill nunca volta no tempo. Cada gateway manda o seu "agora", e os scripts chegam
  -- ao Redis fora de ordem: um "agora" de 2 ms atrás que gravasse last_refill faria a próxima
  -- requisição creditar de novo esses 2 ms. Sob rajada, isso somava fichas que não existem.
  last_refill = math.max(now, previous)
else
  tokens = capacity -- cliente novo (ou chave vencida) começa com o balde cheio
end

local allowed = 0
if tokens >= 1 - EPSILON then
  tokens = math.max(0, tokens - 1)
  allowed = 1
end

local next_allowed = now
if allowed == 0 then next_allowed = now + millis_to_gain(1 - tokens) end
local full_at = now + millis_to_gain(capacity - tokens)

-- %.17g: o Lua converteria o número com 14 dígitos, e o erro se acumularia a cada requisição.
redis.call('HSET', KEYS[1], 'tokens', string.format('%.17g', tokens), 'last_refill', last_refill)
-- Balde que já teria enchido é igual a balde nenhum: a chave vence nesse instante.
redis.call('PEXPIRE', KEYS[1], math.max(1, full_at - now))

return {allowed, math.floor(tokens + EPSILON), full_at, next_allowed}
