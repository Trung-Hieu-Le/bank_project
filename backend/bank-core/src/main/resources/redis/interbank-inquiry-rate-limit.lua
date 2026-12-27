-- KEYS[1] = interbank:inquiry:rl:{userId}:{epochMinute}
-- ARGV[1] = giới hạn   ARGV[2] = TTL (ms)
local count = redis.call('INCR', KEYS[1])
if count == 1 or redis.call('PTTL', KEYS[1]) <= 0 then
  redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2]))
end
if count > tonumber(ARGV[1]) then
  return {'LIMITED', redis.call('PTTL', KEYS[1])}
end
return {'OK', count}
