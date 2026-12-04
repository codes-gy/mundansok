package dev.codesgy.mundansok.scan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.Members;
import dev.codesgy.mundansok.support.TestRows;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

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
}
