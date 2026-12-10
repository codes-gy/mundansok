package dev.codesgy.mundansok.config;

import dev.codesgy.mundansok.member.AttemptStore;
import dev.codesgy.mundansok.member.InMemoryAttemptStore;
import dev.codesgy.mundansok.member.RedisAttemptStore;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.security.SpringSessionBackedSessionRegistry;

/**
 * 로그인 세션 · 시도 기록을 어디에 둘지 (ADR 0009).
 * - 기본: 서버 메모리. 서버 한 대 · 개발 · 테스트용. 재시작하면 로그아웃되고 기록이 지워진다
 * - redis 프로필(SPRING_PROFILES_ACTIVE=redis): Spring Session Data Redis + Redis 시도 기록. 서버 여러 대가 같은 세션 · 기록을 본다
 */
@Configuration
public class SessionConfig {

    @Configuration
    @Profile("!redis")
    static class InMemory {

        /** 비밀번호를 재설정하면 그 회원의 세션을 끊을 수 있게 이 서버의 세션을 회원별로 기록한다 */
        @Bean
        SessionRegistry sessionRegistry() {
            return new SessionRegistryImpl();
        }

        @Bean
        AttemptStore attemptStore(Clock clock) {
            return new InMemoryAttemptStore(clock);
        }
    }

    @Configuration
    @Profile("redis")
    static class Redis {

        /**
         * Spring Session이 회원 이름(MemberPrincipal.getName)으로 색인한 세션 목록을 쓴다.
         * 다른 서버에서 만든 세션도 찾아 만료시킬 수 있다(만료 표시도 Redis에 저장된다)
         */
        @Bean
        <S extends Session> SessionRegistry sessionRegistry(FindByIndexNameSessionRepository<S> sessions) {
            return new SpringSessionBackedSessionRegistry<>(sessions);
        }

        @Bean
        AttemptStore attemptStore(StringRedisTemplate redis, Clock clock) {
            return new RedisAttemptStore(redis, clock);
        }
    }
}
