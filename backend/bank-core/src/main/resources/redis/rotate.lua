-- KEYS[1] = iam:rt:{old}   KEYS[2] = iam:rt:{new}
-- ARGV[1] = tiền tố rt     ARGV[2] = tiền tố rtu   ARGV[3] = ttl (ms)   ARGV[4] = băm token mới
local state = redis.call('HGET', KEYS[1], 'state')
if not state then
  return {'NOT_FOUND'}
end
local uid = redis.call('HGET', KEYS[1], 'uid')
local rtu = ARGV[2] .. uid
if state == 'ROTATED' then
  local members = redis.call('SMEMBERS', rtu)
  for _, h in ipairs(members) do
    redis.call('DEL', ARGV[1] .. h)
  end
  redis.call('DEL', rtu, KEYS[1])
  return {'REUSED', uid}
end
redis.call('HSET', KEYS[1], 'state', 'ROTATED')
redis.call('HSET', KEYS[2], 'uid', uid, 'state', 'ACTIVE')
redis.call('PEXPIRE', KEYS[2], ARGV[3])
redis.call('SADD', rtu, ARGV[4])
redis.call('PEXPIRE', rtu, ARGV[3])
return {'OK', uid}
