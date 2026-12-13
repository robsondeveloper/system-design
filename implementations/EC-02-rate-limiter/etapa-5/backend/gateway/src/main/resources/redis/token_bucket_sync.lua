-- Etapa 5: o acerto do balde local de um gateway com o Redis (regras com sync: periodic).
--
-- O gateway já deixou passar `consumed` requisições sem perguntar ao Redis. Aqui elas são
-- descontadas de uma vez, e o gateway recebe de volta quantas fichas sobraram no balde global,
-- que é o que os OUTROS gateways também gastaram. É a versão "em lote" do token_bucket.lua.
--
-- A diferença importante: o saldo pode ficar negativo. As requisições já foram atendidas; não há
-- como desfazê-las. Se três gateways gastaram 100 cada num balde de 100, o saldo vai a -200, e o
-- cliente fica bloqueado até a dívida ser paga pelo refill. Assim o limite fica frouxo no curto
-- prazo (entre dois acertos), mas a média no longo prazo continua sendo a taxa da regra.
--
-- A dívida tem teto: -capacidade. Sem ele, um Redis fora por minutos (os gateways decidindo
-- sozinhos e acumulando o que gastaram) deixaria clientes legítimos bloqueados por minutos
-- depois da volta. Com ele, o pior caso é o tempo de encher o balde uma vez e mais um pouco.
--
-- KEYS[1]  rl:tb:{regra}:{cliente}
-- ARGV[1]  capacidade
-- ARGV[2]  fichas por ms
-- ARGV[3]  agora (ms), no relógio do gateway
-- ARGV[4]  quantas requisições o gateway deixou passar desde o último acerto
-- ARGV[5]  1 = primeiro contato: além de descontar, tenta gastar uma ficha para a requisição que
--          está esperando (como o token_bucket.lua). Assim o cliente que aparece uma vez custa
--          uma ida ao Redis, e não duas (ler agora e acertar depois).
--
-- Devolve {saldo, permitida (0/1)}. O saldo vai como texto (%.17g): o Redis truncaria um número
-- do Lua para inteiro.
local capacity = tonumber(ARGV[1])
local rate = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local consumed = tonumber(ARGV[4])
local try_acquire = ARGV[5] == '1'

local state = redis.call('HMGET', KEYS[1], 'tokens', 'last_refill')
local tokens
local last_refill = now
if state[1] then
  -- Refill preguiçoso, e last_refill que nunca volta no tempo: igual ao token_bucket.lua.
  local previous = tonumber(state[2])
  tokens = math.min(capacity, tonumber(state[1]) + math.max(0, now - previous) * rate)
  last_refill = math.max(now, previous)
else
  tokens = capacity -- cliente novo (ou chave vencida) começa com o balde cheio
end

tokens = math.max(-capacity, tokens - consumed)

local allowed = 0
if try_acquire and tokens >= 1 - 1e-9 then
  tokens = math.max(0, tokens - 1)
  allowed = 1
end

redis.call('HSET', KEYS[1], 'tokens', string.format('%.17g', tokens), 'last_refill', last_refill)
-- A chave vence quando o balde estaria cheio de novo; com dívida, isso demora mais.
redis.call('PEXPIRE', KEYS[1], math.max(1, math.ceil((capacity - tokens) / rate)))

return {string.format('%.17g', tokens), allowed}
