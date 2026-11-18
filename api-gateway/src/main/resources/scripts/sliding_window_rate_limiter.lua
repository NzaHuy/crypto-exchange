-- Redis Sliding Window Log Rate Limiter using Sorted Set (ZSET)
-- KEYS[1]: Rate limit key, e.g. rl:{auth:login:192.168.1.1}
-- ARGV[1]: Current timestamp in milliseconds (now_ms)
-- ARGV[2]: Window size in milliseconds (window_ms)
-- ARGV[3]: Maximum allowed requests in window (limit)
-- ARGV[4]: Unique request identifier for member uniqueness

local key = KEYS[1]
local window_ms = tonumber(ARGV[2])
local limit = tonumber(ARGV[3])
local request_id = ARGV[4]

-- Prefer Redis atomic server time to eliminate clock skew across distributed gateway nodes
local now_ms = tonumber(ARGV[1])
local redis_time = redis.call('TIME')
if redis_time and #redis_time >= 2 then
    now_ms = tonumber(redis_time[1]) * 1000 + math.floor(tonumber(redis_time[2]) / 1000)
end

local clear_before = now_ms - window_ms

-- 1. Evict elements older than the current sliding window
redis.call('ZREMRANGEBYSCORE', key, '-inf', clear_before)

-- 2. Count active requests within the current window
local current_count = redis.call('ZCARD', key)

-- Set TTL to ensure key cleanup when idle and prevent premature expiration during continuous floods
local ttl_seconds = math.ceil(window_ms / 1000) * 2

local function get_oldest_timestamp()
    local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
    if oldest and #oldest >= 2 then
        return tonumber(oldest[2])
    end
    return now_ms
end

local allowed = 0
local remaining = 0

if current_count < limit then
    -- Request is allowed: record member with score = now_ms
    allowed = 1
    remaining = limit - (current_count + 1)
    local member = now_ms .. ':' .. request_id
    redis.call('ZADD', key, now_ms, member)
end

-- Refresh TTL in both allowed and rejected scenarios to maintain key lifecycle
redis.call('EXPIRE', key, ttl_seconds)

-- Calculate reset epoch seconds based on oldest request in active window
local oldest_ts = get_oldest_timestamp()
local reset_ms = oldest_ts + window_ms
local reset_epoch_seconds = math.ceil(reset_ms / 1000)
local retry_after = 0
if allowed == 0 then
    retry_after = math.max(1, math.ceil((reset_ms - now_ms) / 1000))
end

return {allowed, limit, remaining, reset_epoch_seconds, retry_after}

