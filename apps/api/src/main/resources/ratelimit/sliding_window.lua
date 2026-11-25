-- Sliding window, weighted counter (ADR-035/036). KEYS[1] = the counters (a hash).
-- ARGV[1] = limit, ARGV[2] = window in milliseconds.
-- Returns {allowed (0/1), remaining, retryAfterMillis}.
local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local index = math.floor(now / window)
local elapsed = (now % window) / window

local state = redis.call('HMGET', KEYS[1], 'i', 'c', 'p')
local i = tonumber(state[1])
local current = tonumber(state[2]) or 0
local previous = tonumber(state[3]) or 0
if i == nil or index - i >= 2 then
  current = 0
  previous = 0
elseif index - i == 1 then
  previous = current
  current = 0
end

local estimate = current + previous * (1 - elapsed)
local allowed = 0
local remaining = 0
local retry = 0
if estimate + 1 <= limit then
  current = current + 1
  allowed = 1
  remaining = math.floor(limit - estimate - 1)
else
  retry = math.ceil((1 - elapsed) * window)
  if previous > 0 then
    local needed = 1 - (limit - 1 - current) / previous
    if needed > elapsed and needed <= 1 then
      retry = math.ceil((needed - elapsed) * window)
    end
  end
end
redis.call('HSET', KEYS[1], 'i', index, 'c', current, 'p', previous)
redis.call('PEXPIRE', KEYS[1], 2 * window)
return {allowed, remaining, retry}
