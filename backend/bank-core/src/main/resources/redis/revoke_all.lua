-- KEYS[1] = iam:rtu:{uid}   ARGV[1] = tiền tố rt
local members = redis.call('SMEMBERS', KEYS[1])
for _, h in ipairs(members) do
  redis.call('DEL', ARGV[1] .. h)
end
redis.call('DEL', KEYS[1])
return #members
