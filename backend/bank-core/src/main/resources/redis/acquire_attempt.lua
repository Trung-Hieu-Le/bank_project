-- KEYS[1] = iam:fail:{hash}
-- ARGV[1] = max   ARGV[2] = cửa sổ đếm (ms)   ARGV[3] = thời gian khóa (ms)
local max = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local lock = tonumber(ARGV[3])
local count = tonumber(redis.call('GET', KEYS[1]) or '0')
if count >= max then
  local pttl = redis.call('PTTL', KEYS[1])
  if pttl <= 0 then
    -- mất TTL: đặt lại, vẫn coi là khóa (fail-closed)
    redis.call('PEXPIRE', KEYS[1], lock)
    pttl = lock
  end
  return {'LOCKED', pttl}
end
count = redis.call('INCR', KEYS[1])
if count == 1 or redis.call('PTTL', KEYS[1]) <= 0 then
  redis.call('PEXPIRE', KEYS[1], window)
end
if count == max then
  redis.call('PEXPIRE', KEYS[1], lock)
end
return {'ACQUIRED', count}
