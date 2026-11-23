-- Redis Token Bucket Rate Limiter
-- KEYS[1]: Tokens key (e.g. rl:{user:orders:{userId}}:tokens)
-- KEYS[2]: Timestamp key (e.g. rl:{user:orders:{userId}}:ts)
-- ARGV[1]: Replenish rate (tokens per second)
-- ARGV[2]: Burst capacity (maximum tokens)
-- ARGV[3]: Requested tokens (usually 1)

local tokens_key = KEYS[1]
local timestamp_key = KEYS[2]

local replenish_rate = tonumber(ARGV[1])
local burst_capacity = tonumber(ARGV[2])
local requested = tonumber(ARGV[3]) or 1

-- Obtain atomic server time from Redis to eliminate clock drift across distributed gateway nodes
local time = redis.call('TIME')
local now_sec = tonumber(time[1])
local now_usec = tonumber(time[2])
local now = now_sec + (now_usec / 1000000)

local last_tokens = tonumber(redis.call('get', tokens_key))
local last_refreshed = tonumber(redis.call('get', timestamp_key))

if last_tokens == nil or last_refreshed == nil then
    last_tokens = burst_capacity
    last_refreshed = now
end

-- Calculate newly replenished tokens based on elapsed duration
local delta = math.max(0, now - last_refreshed)
local filled_tokens = math.min(burst_capacity, last_tokens + (delta * replenish_rate))

local allowed = 0
local remaining = filled_tokens

if filled_tokens >= requested then
    allowed = 1
    remaining = filled_tokens - requested
end

-- Refresh tokens and timestamp (persists consumption or refreshes timestamp during continuous saturation)
redis.call('set', tokens_key, remaining)
redis.call('set', timestamp_key, now)

-- Set TTL to ensure key cleanup when idle
local ttl = math.max(60, math.ceil(burst_capacity / replenish_rate) * 2)
redis.call('expire', tokens_key, ttl)
redis.call('expire', timestamp_key, ttl)

-- Calculate reset epoch timestamp (when bucket will be fully refilled)
local missing_tokens = burst_capacity - remaining
local time_to_fill = 0
if missing_tokens > 0 then
    time_to_fill = math.ceil(missing_tokens / replenish_rate)
end
local reset_epoch_seconds = math.floor(now_sec + time_to_fill)

local retry_after = 0
if allowed == 0 then
    retry_after = math.max(1, math.ceil(1 / replenish_rate))
end

return {allowed, burst_capacity, math.floor(remaining), reset_epoch_seconds, retry_after}
