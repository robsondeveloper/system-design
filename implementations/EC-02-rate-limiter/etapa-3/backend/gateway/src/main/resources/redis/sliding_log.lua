-- Sliding window log no Redis: um sorted set por cliente, com o instante de cada requisição
-- aceita como score. Tirar os velhos, contar, decidir e inserir acontecem num passo só.
--
-- KEYS[1]  rl:sl:{cliente}
-- ARGV[1]  limite
-- ARGV[2]  agora (ms)
-- ARGV[3]  tamanho da janela (ms)
-- ARGV[4]  membro único para esta requisição (duas no mesmo ms não podem se sobrescrever)
--
-- Devolve {permitida (0/1), restantes, cheio_em_ms, próxima_permitida_em_ms}.
local limit = tonumber(ARGV[1])
local now = tonumber(ARGV[2])
local window = tonumber(ARGV[3])

-- Um instante t está na janela se t > agora − janela. O resto sai.
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)
local count = redis.call('ZCARD', KEYS[1])

-- Só as aceitas entram no log, como na versão em memória: o log nunca passa de `limit`.
local allowed = 0
if count < limit then
  redis.call('ZADD', KEYS[1], now, ARGV[4])
  count = count + 1
  allowed = 1
end

local oldest = tonumber(redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')[2])
local newest = tonumber(redis.call('ZRANGE', KEYS[1], -1, -1, 'WITHSCORES')[2])

-- O log inteiro vence quando o mais novo sai da janela: é aí que ele equivale a log nenhum.
redis.call('PEXPIRE', KEYS[1], newest + window - now)

local next_allowed = now
if allowed == 0 then next_allowed = oldest + window end
return {allowed, limit - count, newest + window, next_allowed}
