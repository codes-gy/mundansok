package dev.codesgy.mundansok.scan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codesgy.mundansok.check.Check;
import dev.codesgy.mundansok.check.CheckFinding;
import dev.codesgy.mundansok.check.Severity;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.TestRows;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 결과를 저장하다 실패한 점검이 RUNNING으로 남아 화면이 계속 폴링하지 않는지 */
@SpringBootTest
@Import(FakeNetwork.class)
class ScanRunnerFailureTest {

    @Autowired
    ScanRepository scans;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    Clock clock;

    @Autowired
    ScanMetrics metrics;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 결과_저장에_실패하면_FAILED로_끝낸다() {
        Long domainId = TestRows.verifiedDomain(jdbc, "savefail.example.com");
        Long scanId = TestRows.scan(jdbc, domainId, "QUEUED", Instant.now());

        Check check = new Check() {
            @Override
            public String id() {
                return "tls";
            }

            @Override
            public List<CheckFinding> run(String host) {
                return List.of(new CheckFinding(id(), Severity.LOW, "제목", "근거", "조치"));
            }
        };
        ScanRunner runner = new ScanRunner(List.of(check), scans, failingFindings(), tx, clock, metrics);

        runner.run(scanId, "savefail.example.com");

        Map<String, Object> row = jdbc.queryForMap("SELECT status, error, finished_at FROM scan WHERE id = ?", scanId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat((String) row.get("error")).contains("결과를 저장하지 못함");
        assertThat(row.get("finished_at")).isNotNull();
    }

    /** save를 부르면 DB 오류를 내는 가짜 저장소 */
    private static FindingRepository failingFindings() {
        return (FindingRepository) Proxy.newProxyInstance(FindingRepository.class.getClassLoader(),
                new Class<?>[] {FindingRepository.class}, (proxy, method, args) -> {
                    throw new DataAccessResourceFailureException("DB 연결 끊김");
                });
    }
}
