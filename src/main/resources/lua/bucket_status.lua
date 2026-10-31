local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local refill_rate = tonumber(ARGV[2])

if redis.call('EXISTS', key) == 0 then
    return {0, 0, 0, -2}
end

local tokens = tonumber(redis.call('HGET', key, 'tokens'))
local last_refill = tonumber(redis.call('HGET', key, 'last_refill_time'))
if not tokens or not last_refill or tokens < 0 or last_refill < 0
    or tokens ~= math.floor(tokens) or last_refill ~= math.floor(last_refill) then
    return redis.error_reply('INVALID_BUCKET_STATE')
end

local redis_time = redis.call('TIME')
local now = tonumber(redis_time[1]) * 1000 + math.floor(tonumber(redis_time[2]) / 1000)
local effective_now = math.max(now, last_refill)
tokens = math.min(tokens, capacity)

if tokens == capacity then
    last_refill = effective_now
else
    local elapsed_seconds = math.floor((effective_now - last_refill) / 1000)
    if elapsed_seconds > 0 then
        local seconds_to_fill = math.ceil((capacity - tokens) / refill_rate)
        if elapsed_seconds >= seconds_to_fill then
            tokens = capacity
            last_refill = effective_now
        else
            tokens = tokens + elapsed_seconds * refill_rate
            last_refill = last_refill + elapsed_seconds * 1000
        end
    end
end

return {1, tokens, last_refill, redis.call('PTTL', key)}
