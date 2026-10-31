local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local refill_rate = tonumber(ARGV[2])
local request_cost = tonumber(ARGV[3])

if not capacity or capacity < 1 or capacity ~= math.floor(capacity) then
    return redis.error_reply('INVALID_CAPACITY')
end
if not refill_rate or refill_rate < 1 or refill_rate ~= math.floor(refill_rate) then
    return redis.error_reply('INVALID_REFILL_RATE')
end
if not request_cost or request_cost < 1 or request_cost ~= math.floor(request_cost) then
    return redis.error_reply('INVALID_REQUEST_COST')
end
if request_cost > capacity then
    return redis.error_reply('REQUEST_COST_EXCEEDS_CAPACITY')
end

local redis_time = redis.call('TIME')
local now = tonumber(redis_time[1]) * 1000 + math.floor(tonumber(redis_time[2]) / 1000)
local tokens
local last_refill

if redis.call('EXISTS', key) == 0 then
    tokens = capacity
    last_refill = now
else
    local stored_tokens = redis.call('HGET', key, 'tokens')
    local stored_last_refill = redis.call('HGET', key, 'last_refill_time')
    tokens = tonumber(stored_tokens)
    last_refill = tonumber(stored_last_refill)

    if not tokens or not last_refill or tokens < 0 or last_refill < 0
        or tokens ~= math.floor(tokens) or last_refill ~= math.floor(last_refill) then
        return redis.error_reply('INVALID_BUCKET_STATE')
    end
end

local effective_now = math.max(now, last_refill)
tokens = math.min(tokens, capacity)

if tokens == capacity then
    last_refill = effective_now
else
    local elapsed_millis = effective_now - last_refill
    local elapsed_seconds = math.floor(elapsed_millis / 1000)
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

local allowed = 0
if tokens >= request_cost then
    allowed = 1
    tokens = tokens - request_cost
end

local elapsed_since_refill = effective_now - last_refill
local millis_to_next_refill = 1000 - (elapsed_since_refill % 1000)
local tokens_to_fill = capacity - tokens
local seconds_to_fill = math.ceil(tokens_to_fill / refill_rate)
local reset_time = effective_now + millis_to_next_refill + (seconds_to_fill - 1) * 1000
local retry_after = 0

if allowed == 0 then
    local seconds_to_allow = math.ceil((request_cost - tokens) / refill_rate)
    retry_after = millis_to_next_refill + (seconds_to_allow - 1) * 1000
end

local ttl_millis = math.max(1000, reset_time - effective_now + 1000)
redis.call('HSET', key, 'tokens', tokens, 'last_refill_time', last_refill)
redis.call('PEXPIRE', key, ttl_millis)

return {allowed, tokens, last_refill, retry_after, reset_time}
