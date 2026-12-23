local campaign = KEYS[1]
local pending = KEYS[2]
local order_id = ARGV[1]
local buyer = 'buyer:' .. ARGV[2]
local outcome = ARGV[4]

if redis.call('HGET', pending, order_id) ~= ARGV[2] .. ':' .. ARGV[3] then
    return 0
end

if redis.call('HGET', campaign, buyer) == order_id then
    if outcome == 'ALREADY_ORDERED' then
        redis.call('HINCRBY', campaign, 'stock', 1)
        redis.call('HSET', campaign, buyer, ARGV[5])
    elseif outcome == 'STOCK_EXHAUSTED' then
        redis.call('HSET', campaign, 'stock', 0)
    elseif outcome == 'OUTSIDE_WINDOW' then
        redis.call('HINCRBY', campaign, 'stock', 1)
    end
end
redis.call('HDEL', pending, order_id)
return 1
