package dev.codesgy.mundansok.scan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.Members;
import dev.codesgy.mundansok.support.TestRows;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 같은 도메인에 점검 요청이 동시에 들어와도 쿨다운을 한 번만 통과해야 한다 */
@SpringBootTest
@Import(FakeNetwork.class)
class ScanConcurrencyTest {

    private static final int THREADS = 16;

    @Autowired
    ScanService scans;

    @Autowired
    JdbcTemplate jdbc;

    @RepeatedTest(3)
    void 동시에_요청해도_점검은_하나만_만든다() throws Exception {
        Long memberId = Members.create(jdbc, "race-" + System.nanoTime() + "@example.com");
        Long domainId = TestRows.verifiedDomain(jdbc, "race-" + System.nanoTime() + ".example.com", memberId);

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int i = 0; i < THREADS; i++) {
                Callable<String> call = () -> {
                    ready.countDown();
                    start.await();
                    try {
                        scans.request(domainId, memberId);
                        return "ACCEPTED";
                    } catch (ApiException e) {
                        return e.code();
                    }
                };
                results.add(pool.submit(call));
            }
            ready.await();
            start.countDown();

            List<String> codes = new ArrayList<>();
            for (Future<String> result : results) codes.add(result.get());

            Integer created = jdbc.queryForObject("SELECT COUNT(*) FROM scan WHERE domain_id = ?", Integer.class, domainId);
            assertThat(created).isEqualTo(1);
            assertThat(codes).containsOnlyOnce("ACCEPTED");
            assertThat(codes).filteredOn(code -> !code.equals("ACCEPTED")).containsOnly("SCAN_COOLDOWN");
        } finally {
            pool.shutdownNow();
        }
    }

    @Autowired
    PlatformTransactionManager transactionManager;

    /**
     * 남의 도메인 id로 점검을 요청하면 도메인 행 잠금을 잡기 전에 404로 끝나야 한다.
     * 잠금부터 잡으면 로그인한 누구나 아무 도메인 id나 찔러 주인의 점검 요청을 기다리게 만들 수 있다 (4차 리뷰)
     */
    @Test
    void 소유하지_않은_회원은_도메인_잠금을_기다리지_않고_404를_받는다() throws Exception {
        Long owner = Members.create(jdbc, "lock-owner-" + System.nanoTime() + "@example.com");
        Long stranger = Members.create(jdbc, "lock-stranger-" + System.nanoTime() + "@example.com");
        Long domainId = TestRows.verifiedDomain(jdbc, "lock-" + System.nanoTime() + ".example.com", owner);

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService holder = Executors.newSingleThreadExecutor();
        try {
            // 주인의 점검 요청이 도메인 행을 잠그고 있는 상황
            Future<?> holding = holder.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM domain WHERE id = ? FOR UPDATE", Long.class, domainId);
                locked.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

            long started = System.nanoTime();
            String code;
            try {
                scans.request(domainId, stranger);
                code = "ACCEPTED";
            } catch (ApiException e) {
                code = e.code();
            } catch (RuntimeException e) {
                code = e.getClass().getSimpleName();
            }
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            release.countDown();
            holding.get(10, TimeUnit.SECONDS);

            assertThat(code).isEqualTo("DOMAIN_NOT_FOUND");
            assertThat(took).isLessThan(Duration.ofMillis(500));
        } finally {
            release.countDown();
            holder.shutdownNow();
        }
    }
}
