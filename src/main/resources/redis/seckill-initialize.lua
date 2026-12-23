local campaign = KEYS[1]
if redis.call('EXISTS', campaign) == 0 then
    redis.call('HSET', campaign, 'stock', ARGV[1], 'starts', ARGV[2], 'ends', ARGV[3])
    redis.call('PEXPIREAT', campaign, ARGV[4])
end
return 1
