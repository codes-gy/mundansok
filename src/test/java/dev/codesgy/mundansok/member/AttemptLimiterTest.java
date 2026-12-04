package dev.codesgy.mundansok.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AttemptLimiterTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-05T00:00:00Z"));
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    private final AttemptLimiter limiter = new AttemptLimiter(3, Duration.ofMinutes(15), clock);

    @Test
    void 정한_횟수만큼_실패하면_기간이_끝날_때까지_막는다() {
        for (int i = 0; i < 2; i++) limiter.recordFailure("k");
        assertThat(limiter.blockedFor("k")).isEmpty();

        limiter.recordFailure("k");
        assertThat(limiter.blockedFor("k")).contains(Duration.ofMinutes(15));

        now.set(now.get().plus(Duration.ofMinutes(10)));
        assertThat(limiter.blockedFor("k")).contains(Duration.ofMinutes(5));

        now.set(now.get().plus(Duration.ofMinutes(5)));
        assertThat(limiter.blockedFor("k")).isEmpty();
    }

    @Test
    void 실패는_첫_실패부터_기간_안에서만_센다() {
        limiter.recordFailure("k");
        limiter.recordFailure("k");
        now.set(now.get().plus(Duration.ofMinutes(16)));
        limiter.recordFailure("k");
        assertThat(limiter.blockedFor("k")).isEmpty();
    }

    @Test
    void 성공하면_실패_기록을_지운다() {
        limiter.recordFailure("k");
        limiter.recordFailure("k");
        limiter.reset("k");
        limiter.recordFailure("k");
        assertThat(limiter.blockedFor("k")).isEmpty();
        assertThat(limiter.blockedFor("other")).isEmpty();
    }
}
