package dev.codesgy.mundansok.member;

import java.time.Clock;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 저장소도 메모리 저장소와 같은 규칙인지. Redis가 있어야 해서 MUNDANSOK_TEST_REDIS_HOST가 있을 때만 돈다
 * (CI는 redis 서비스 컨테이너를 붙여 돌린다 — .github/workflows/ci.yml)
 */
@EnabledIfEnvironmentVariable(named = "MUNDANSOK_TEST_REDIS_HOST", matches = ".+")
class RedisAttemptStoreTest extends AttemptStoreContract {

    static LettuceConnectionFactory connections;

    @BeforeAll
    static void connect() {
        String host = System.getenv("MUNDANSOK_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("MUNDANSOK_TEST_REDIS_PORT", "6379"));
        connections = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        connections.afterPropertiesSet();
        connections.start();
    }

    @AfterAll
    static void disconnect() {
        connections.destroy();
    }

    @Override
    AttemptStore newStore(Clock clock) {
        StringRedisTemplate redis = new StringRedisTemplate(connections);
        redis.afterPropertiesSet();
        return new RedisAttemptStore(redis, clock);
    }
}
