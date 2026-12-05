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

    @Test
    void tryAcquire는_확인과_세기를_한_번에_해서_동시에_불러도_한도만큼만_통과시킨다() throws Exception {
        int threads = 32;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger passed = new java.util.concurrent.atomic.AtomicInteger();
        java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                if (limiter.tryAcquire("k").isEmpty()) passed.incrementAndGet();
                return null;
            }));
        }
        go.countDown();
        for (var future : futures) future.get();
        pool.shutdown();

        assertThat(passed.get()).isEqualTo(3);
        assertThat(limiter.tryAcquire("k")).contains(Duration.ofMinutes(15));
    }

    @Test
    void release는_미리_센_시도_하나를_되돌린다() {
        limiter.tryAcquire("k");
        limiter.tryAcquire("k");
        limiter.tryAcquire("k");
        assertThat(limiter.blockedFor("k")).isPresent();

        limiter.release("k");
        assertThat(limiter.blockedFor("k")).isEmpty();
        assertThat(limiter.tryAcquire("k")).isEmpty();
        assertThat(limiter.tryAcquire("k")).isPresent();
    }
}
