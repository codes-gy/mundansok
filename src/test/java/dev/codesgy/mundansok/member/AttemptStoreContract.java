package dev.codesgy.mundansok.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 시도 저장소(메모리 · Redis)가 같은 규칙으로 동작하는지 보는 공통 테스트 (ADR 0009).
 * 규칙: free번까지는 바로 시도할 수 있고, 그 뒤로는 시도할 때마다 base, 2·base, 4·base … (최대 max)를 기다려야 한다.
 * 마지막 시도 뒤 지연 + window 동안 시도가 없으면 잊는다
 */
abstract class AttemptStoreContract {

    static final AttemptPolicy POLICY = new AttemptPolicy(3, Duration.ofSeconds(5), Duration.ofMinutes(1), Duration.ofMinutes(15));

    final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-05T00:00:00Z"));
    final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    AttemptStore store;
    String key;

    abstract AttemptStore newStore(Clock clock);

    @BeforeEach
    void setUpStore() {
        store = newStore(clock);
        key = "test:" + System.nanoTime();
    }

    void advance(Duration duration) {
        now.set(now.get().plus(duration));
    }

    @Test
    void 정한_횟수까지는_바로_시도하고_그_뒤로는_지연이_두_배씩_늘어난다() {
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        // 3번째 시도 뒤 5초
        assertThat(store.tryAcquire(key, POLICY)).contains(Duration.ofSeconds(5));
        advance(Duration.ofSeconds(5));
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        // 4번째 시도 뒤 10초
        advance(Duration.ofSeconds(9));
        assertThat(store.tryAcquire(key, POLICY)).contains(Duration.ofSeconds(1));
        advance(Duration.ofSeconds(1));
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        // 20초, 40초, 그다음은 최대 1분
        advance(Duration.ofSeconds(20));
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        advance(Duration.ofSeconds(40));
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        assertThat(store.tryAcquire(key, POLICY)).contains(Duration.ofMinutes(1));
    }

    @Test
    void 막힌_동안의_시도는_세지_않는다() {
        for (int i = 0; i < 3; i++) store.tryAcquire(key, POLICY);
        for (int i = 0; i < 10; i++) assertThat(store.tryAcquire(key, POLICY)).isPresent();
        advance(Duration.ofSeconds(5));
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        assertThat(store.tryAcquire(key, POLICY)).contains(Duration.ofSeconds(10));
    }

    @Test
    void 지연이_끝나고_window_동안_시도가_없으면_잊는다() {
        for (int i = 0; i < 3; i++) store.tryAcquire(key, POLICY);
        advance(Duration.ofSeconds(5).plus(Duration.ofMinutes(15)));
        for (int i = 0; i < 3; i++) assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        assertThat(store.tryAcquire(key, POLICY)).contains(Duration.ofSeconds(5));
    }

    @Test
    void reset은_기록을_지우고_release는_한_번을_되돌린다() {
        for (int i = 0; i < 3; i++) store.tryAcquire(key, POLICY);
        store.release(key);
        // 2번으로 돌아가고 지연도 풀린다
        assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        assertThat(store.tryAcquire(key, POLICY)).contains(Duration.ofSeconds(5));

        store.reset(key);
        for (int i = 0; i < 3; i++) assertThat(store.tryAcquire(key, POLICY)).isEmpty();
        // 다른 키는 상관없다
        assertThat(store.tryAcquire(key + ":other", POLICY)).isEmpty();
    }

    @Test
    void 동시에_불러도_정한_횟수만큼만_통과시킨다() throws Exception {
        int threads = 24;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger passed = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                if (store.tryAcquire(key, POLICY).isEmpty()) passed.incrementAndGet();
                return null;
            }));
        }
        go.countDown();
        for (Future<?> future : futures) future.get();
        pool.shutdown();
        assertThat(passed.get()).isEqualTo(3);
    }
}
