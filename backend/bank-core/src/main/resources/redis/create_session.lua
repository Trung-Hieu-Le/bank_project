-- KEYS[1] = iam:rt:{hash}   KEYS[2] = iam:rtu:{uid}
-- ARGV[1] = uid   ARGV[2] = ttl (ms)   ARGV[3] = băm token
redis.call('HSET', KEYS[1], 'uid', ARGV[1], 'state', 'ACTIVE')
redis.call('PEXPIRE', KEYS[1], ARGV[2])
redis.call('SADD', KEYS[2], ARGV[3])
redis.call('PEXPIRE', KEYS[2], ARGV[2])
return 1
