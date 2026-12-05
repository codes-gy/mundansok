package dev.codesgy.mundansok.member;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Redis에 두는 시도 기록. 여러 서버가 같은 기록을 본다 (ADR 0009, redis 프로필).
 * 확인과 세기를 Lua 스크립트 하나로 돌려 원자적으로 처리한다. 시각은 서버 Clock 값을 넘겨 메모리 구현과 같은 규칙으로 계산하고,
 * Redis 키 만료(PEXPIRE)는 정리용으로만 쓴다
 */
public class RedisAttemptStore implements AttemptStore {

    private static final String PREFIX = "mundansok:attempt:";

    /** KEYS[1] 키 · ARGV: 지금(ms), free, base(ms), max(ms), window(ms). 막혔으면 남은 ms, 받았으면 -1 */
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            local now = tonumber(ARGV[1])
            local free = tonumber(ARGV[2])
            local base = tonumber(ARGV[3])
            local max = tonumber(ARGV[4])
            local window = tonumber(ARGV[5])
            local state = redis.call('HMGET', KEYS[1], 'a', 'n', 'e')
            local attempts = tonumber(state[1]) or 0
            local nextAt = tonumber(state[2]) or 0
            local expiresAt = tonumber(state[3]) or 0
            if now >= expiresAt then attempts = 0; nextAt = 0 end
            if now < nextAt then return nextAt - now end
            attempts = attempts + 1
            local delay = 0
            if attempts >= free then
              delay = base * (2 ^ math.min(attempts - free, 30))
              if delay > max then delay = max end
            end
            nextAt = now + delay
            expiresAt = nextAt + window
            redis.call('HSET', KEYS[1], 'a', attempts, 'n', nextAt, 'e', expiresAt)
            redis.call('PEXPIRE', KEYS[1], math.max(expiresAt - now, 1))
            return -1
            """, Long.class);

    /** KEYS[1] 키 · ARGV: 지금(ms) */
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            local attempts = tonumber(redis.call('HGET', KEYS[1], 'a'))
            if not attempts then return 0 end
            if attempts <= 1 then redis.call('DEL', KEYS[1]); return 0 end
            redis.call('HSET', KEYS[1], 'a', attempts - 1, 'n', ARGV[1])
            return attempts - 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisAttemptStore(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    public Optional<Duration> tryAcquire(String key, AttemptPolicy policy) {
        Long result = redis.execute(ACQUIRE, List.of(PREFIX + key),
                String.valueOf(clock.millis()), String.valueOf(policy.freeAttempts()),
                String.valueOf(policy.baseDelay().toMillis()), String.valueOf(policy.maxDelay().toMillis()),
                String.valueOf(policy.window().toMillis()));
        return result == null || result < 0 ? Optional.empty() : Optional.of(Duration.ofMillis(result));
    }

    @Override
    public void release(String key) {
        redis.execute(RELEASE, List.of(PREFIX + key), String.valueOf(clock.millis()));
    }

    @Override
    public void reset(String key) {
        redis.delete(PREFIX + key);
    }
}
