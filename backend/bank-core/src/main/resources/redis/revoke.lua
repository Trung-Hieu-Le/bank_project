-- KEYS[1] = iam:rt:{hash}
-- ARGV[1] = tiền tố rt   ARGV[2] = tiền tố rtu   ARGV[3] = băm token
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
redis.call('DEL', KEYS[1])
redis.call('SREM', rtu, ARGV[3])
return {'OK', uid}
