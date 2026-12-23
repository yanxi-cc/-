local campaign = KEYS[1]
local user = 'buyer:' .. ARGV[1]
local previous = redis.call('HGET', campaign, user)
if previous then
    return {'DUPLICATE', previous}
end

local stock = redis.call('HGET', campaign, 'stock')
if not stock then
    return {'UNINITIALIZED'}
end
local now = redis.call('TIME')
local reserved_at = tonumber(now[1]) * 1000 + math.floor(tonumber(now[2]) / 1000)
if reserved_at < tonumber(redis.call('HGET', campaign, 'starts')) then
    return {'NOT_STARTED'}
end
if reserved_at >= tonumber(redis.call('HGET', campaign, 'ends')) then
    return {'ENDED'}
end
if tonumber(stock) <= 0 then
    return {'SOLD_OUT'}
end

local order_id = ARGV[3]
redis.call('XADD', KEYS[2], '*', 'orderId', order_id, 'voucherId', ARGV[2],
        'userId', ARGV[1], 'reservedAt', string.format('%.0f', reserved_at))
redis.call('HINCRBY', campaign, 'stock', -1)
redis.call('HSET', campaign, user, order_id)
redis.call('HSET', KEYS[3], order_id, ARGV[1] .. ':' .. ARGV[2])
return {'RESERVED', order_id}
