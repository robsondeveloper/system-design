-- Fixed window no Redis, executado atomicamente: nenhum outro comando roda entre o INCR e o
-- PEXPIRE, venha de que gateway vier.
--
-- KEYS[1]  rl:fw:{cliente}:{início da janela, em ms}
-- ARGV[1]  limite
-- ARGV[2]  agora (ms, relógio do gateway)
-- ARGV[3]  fim da janela (ms)
--
-- Devolve {permitida (0/1), restantes, cheio_em_ms, próxima_permitida_em_ms}.
local limit = tonumber(ARGV[1])
local now = tonumber(ARGV[2])
local window_end = tonumber(ARGV[3])

-- O INCR sozinho já é atômico. O script existe pelo PEXPIRE: com dois comandos soltos, um
-- gateway que caísse entre eles deixaria uma chave sem prazo, e o cliente ficaria barrado para
-- sempre depois da primeira janela cheia.
local count = redis.call('INCR', KEYS[1])
if count == 1 then
  -- A chave some quando a janela termina: o Redis faz a limpeza que na memória era do varredor.
  redis.call('PEXPIRE', KEYS[1], window_end - now)
end

local allowed = 0
if count <= limit then allowed = 1 end
return {allowed, math.max(0, limit - count), window_end, window_end}
