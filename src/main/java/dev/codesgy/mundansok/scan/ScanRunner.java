package dev.codesgy.mundansok.scan;

import dev.codesgy.mundansok.check.Check;
import dev.codesgy.mundansok.check.CheckFinding;
import dev.codesgy.mundansok.check.Severity;
import dev.codesgy.mundansok.net.AddressGuard.BlockedAddressException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 점검 하나를 실제로 돌린다. 점검 하나가 실패해도 나머지는 계속 돈다 */
@Component
public class ScanRunner {

    private static final Logger log = LoggerFactory.getLogger(ScanRunner.class);

    private final List<Check> checks;
    private final ScanRepository scans;
    private final FindingRepository findings;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ScanMetrics metrics;

    public ScanRunner(List<Check> checks, ScanRepository scans, FindingRepository findings, TransactionTemplate tx, Clock clock,
            ScanMetrics metrics) {
        this.checks = checks;
        this.scans = scans;
        this.findings = findings;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
    }

    /**
     * 시작 · 결과 저장에서 예외가 나면 점검이 RUNNING으로 남아 화면이 재시작 정리 때까지 계속 폴링한다.
     * 그래서 예외를 잡아 새 트랜잭션에서 FAILED로 바꾼다. 이것마저 실패하면(DB가 내려간 경우 등) 재시작 정리(ScanRecovery)가 맡는다
     */
    public void run(Long scanId, String host) {
        try {
            runChecks(scanId, host);
        } catch (RuntimeException e) {
            log.error("점검 {} 을(를) 끝내지 못했습니다: {}", scanId, host, e);
            markFailed(scanId, "점검 결과를 저장하지 못함 (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void markFailed(Long scanId, String reason) {
        try {
            tx.executeWithoutResult(status -> scans.findById(scanId)
                    .filter(scan -> scan.getStatus() != ScanStatus.DONE && scan.getStatus() != ScanStatus.FAILED)
                    .ifPresent(scan -> scan.fail(reason, clock.instant())));
        } catch (RuntimeException e) {
            log.error("점검 {} 을(를) FAILED로 바꾸지 못했습니다. 재시작 정리에 맡깁니다", scanId, e);
        }
    }

    private void runChecks(Long scanId, String host) {
        tx.executeWithoutResult(status -> scans.findById(scanId).orElseThrow().start());

        List<CheckFinding> results = new ArrayList<>();
        try {
            for (Check check : checks) {
                results.addAll(runOne(check, host));
            }
        } catch (BlockedAddressException e) {
            // 인증 이후 DNS가 내부 주소로 바뀐 경우 — 점검 전체를 멈춘다
            tx.executeWithoutResult(status -> scans.findById(scanId).orElseThrow().fail(e.getMessage(), clock.instant()));
            return;
        }

        tx.executeWithoutResult(status -> {
            results.forEach(result -> findings.save(new Finding(scanId, result)));
            scans.findById(scanId).orElseThrow().finish(Scores.of(results), clock.instant());
        });
    }

    /** 점검 하나를 돌리고 걸린 시간을 결과(ok · failed)별로 남긴다. 내부 주소 차단도 failed로 센다 */
    private List<CheckFinding> runOne(Check check, String host) {
        long started = System.nanoTime();
        boolean ok = false;
        try {
            List<CheckFinding> result = check.run(host);
            ok = true;
            return result;
        } catch (BlockedAddressException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("점검 {} 실패: {}", check.id(), host, e);
            return List.of(new CheckFinding(check.id(), Severity.INFO, "점검을 끝내지 못함",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), "잠시 후 다시 점검해 주세요"));
        } finally {
            metrics.recordCheck(check.id(), ok, Duration.ofNanos(System.nanoTime() - started));
        }
    }
}
