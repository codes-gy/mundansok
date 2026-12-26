package dev.codesgy.mundansok.scan;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.config.ScanProperties;
import dev.codesgy.mundansok.domain.Domain;
import dev.codesgy.mundansok.domain.DomainOwnership;
import dev.codesgy.mundansok.domain.DomainService;
import dev.codesgy.mundansok.member.MemberWithdrawn;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ScanService {

    private static final Logger log = LoggerFactory.getLogger(ScanService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DomainService domains;
    private final ScanRepository scans;
    private final FindingRepository findings;
    private final ScanRunner runner;
    private final Executor executor;
    private final ScanProperties properties;
    private final Clock clock;
    private final ScanMetrics metrics;
    private final TransactionTemplate newTx;

    public ScanService(DomainService domains, ScanRepository scans, FindingRepository findings, ScanRunner runner,
            @Qualifier("scanExecutor") Executor executor, ScanProperties properties, Clock clock, ScanMetrics metrics,
            PlatformTransactionManager transactionManager) {
        this.domains = domains;
        this.scans = scans;
        this.findings = findings;
        this.runner = runner;
        this.executor = executor;
        this.properties = properties;
        this.clock = clock;
        this.metrics = metrics;
        // afterCommit 안에서는 끝난 트랜잭션에 묶이지 않도록 새 트랜잭션으로 지운다
        this.newTx = new TransactionTemplate(transactionManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 점검 기록과, 결과를 볼 때 필요한 조회 토큰 원문. 토큰은 이때 한 번만 돌려준다 */
    public record Requested(Scan scan, String accessToken) {}

    /**
     * 이 회원이 소유 인증한 도메인만, 쿨다운이 지났을 때만 점검을 큐에 넣는다. 실제 점검은 커밋 뒤 별도 스레드에서 돈다.
     * 도메인 행을 잠가 같은 도메인의 동시 요청이 쿨다운 확인을 함께 통과하지 못하게 한다 (뒤 요청은 앞 요청의 커밋을 본 뒤 확인).
     * 쿨다운은 회원이 아니라 도메인 단위 — 여러 회원이 인증해도 대상에는 10분에 한 번만 점검이 나간다
     */
    @Transactional
    public Requested request(Long domainId, Long memberId) {
        // 소유 확인(필요하면 DNS 재확인)을 잠금보다 먼저 한다. 잠금부터 잡으면 남의 도메인 id로도 주인의 요청을 기다리게 만들 수 있고,
        // DNS 조회 시간만큼 행 잠금을 쥐고 있게 된다. 인증 상태는 회원별 행이라 도메인 잠금과 상관없다
        domains.requireVerified(domains.ownership(domainId, memberId));
        Domain domain = domains.getForUpdate(domainId);
        requireCooledDown(domainId);

        String accessToken = newAccessToken();
        Scan scan = scans.save(new Scan(domainId, memberId, clock.instant(), sha256(accessToken)));
        runAfterCommit(scan, domain);
        return new Requested(scan, accessToken);
    }

    /**
     * 매주 자동 점검을 큐에 넣고 다음 시각을 next로 넘긴다 (ADR 0011). 소유 확인은 부르는 쪽(WeeklyScanStarter)이 먼저 한다.
     * 쿨다운은 직접 요청한 점검과 함께 센다
     */
    @Transactional
    public void requestScheduled(Long domainId, Instant next) {
        Domain domain = domains.getForUpdate(domainId);
        requireCooledDown(domainId);
        domain.scheduleAutoScan(next);
        runAfterCommit(scans.save(Scan.scheduled(domainId, clock.instant())), domain);
    }

    private void requireCooledDown(Long domainId) {
        scans.findFirstByDomainIdOrderByCreatedAtDesc(domainId).ifPresent(last -> {
            Duration since = Duration.between(last.getCreatedAt(), clock.instant());
            if (since.compareTo(properties.cooldown()) < 0) {
                long wait = properties.cooldown().minus(since).toMinutes() + 1;
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "SCAN_COOLDOWN", "같은 도메인은 " + wait + "분 뒤에 다시 점검할 수 있어요");
            }
        });
    }

    private void runAfterCommit(Scan scan, Domain domain) {
        Long scanId = scan.getId();
        Long domainId = domain.getId();
        String host = domain.getName();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    executor.execute(() -> runner.run(scanId, host));
                } catch (RejectedExecutionException e) {
                    rejected(scanId, domainId);
                }
            }
        });
    }

    /**
     * 점검 풀(스레드 + 대기열)이 가득 차 점검을 넣지 못한 경우.
     * 이미 커밋된 QUEUED 기록은 아무도 돌리지 않으니 지우고, 503으로 돌려보낸다.
     * FAILED로 남기지 않는 이유: 응답이 오류라 화면은 점검 id를 받지 못하고, 남겨 두면 10분 쿨다운에 걸려 "잠시 후 다시"가 거짓말이 된다.
     * 대상에 요청을 하나도 보내지 않았으니 남길 근거도 없다. 대신 로그와 mundansok.scan.rejected 지표로 남긴다.
     */
    private void rejected(Long scanId, Long domainId) {
        log.warn("점검 풀이 가득 차 점검을 받지 못했습니다: scanId={}, domainId={}", scanId, domainId);
        metrics.scanRejected();
        try {
            newTx.executeWithoutResult(status -> scans.deleteById(scanId));
        } catch (RuntimeException e) {
            // 지우지 못해도 응답은 503으로 — 남은 QUEUED 기록은 다음 시작 때 재시작 정리가 FAILED로 바꾼다
            log.error("거절된 점검 기록을 지우지 못했습니다: scanId={}", scanId, e);
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SCAN_QUEUE_FULL", "지금은 점검 요청이 많아요. 잠시 후 다시 요청해 주세요");
    }

    /**
     * 점검 결과는 두 경우에만 돌려준다 (ADR 0006).
     * 1. 로그인한 회원이 그 도메인을 소유 인증했다. 유효 기간이 지났으면 TXT를 다시 확인한다(없으면 403 DOMAIN_VERIFICATION_EXPIRED)
     * 2. 점검을 요청한 회원이 건넨 공유 링크의 조회 토큰이 맞다
     * 그 밖에는 없는 점검과 똑같이 404로 — 순번 id로 남의 결과를 긁어 가지 못하게, 어떤 id가 있는지도 알려 주지 않는다.
     * 인증 갱신이 일어날 수 있어 쓰기 트랜잭션으로 돈다
     */
    @Transactional
    public Scan get(Long scanId, Long memberId, String accessToken) {
        Scan scan = scans.findById(scanId).orElseThrow(ScanService::notFound);
        if (matches(scan.getAccessTokenHash(), accessToken)) return scan;

        Optional<DomainOwnership> ownership = domains.findOwnership(scan.getDomainId(), memberId)
                .filter(o -> o.getVerifiedAt() != null);
        if (ownership.isEmpty()) throw notFound();
        domains.requireVerified(ownership.get());
        return scan;
    }

    /** 도메인의 가장 최근 점검 (내 도메인 목록에 보여 줄 것) */
    @Transactional(readOnly = true)
    public Optional<Scan> latest(Long domainId) {
        return scans.findFirstByDomainIdOrderByCreatedAtDesc(domainId);
    }

    /** 도메인과 그 점검 이력(최근 것부터) */
    public record History(Domain domain, List<Scan> scans) {}

    /** 도메인의 점검 이력. 점검 요청과 같은 조건으로, 이 회원이 소유 인증한 도메인만 준다 (유효 기간이 지났으면 TXT를 다시 확인) */
    @Transactional
    public History history(Long domainId, Long memberId) {
        DomainOwnership ownership = domains.ownership(domainId, memberId);
        domains.requireVerified(ownership);
        return new History(ownership.getDomain(), scans.findFirst100ByDomainIdOrderByCreatedAtDescIdDesc(domainId));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "SCAN_NOT_FOUND", "점검 기록을 찾을 수 없습니다");
    }

    @Transactional(readOnly = true)
    public List<Finding> findingsOf(Long scanId) {
        return findings.findByScanId(scanId);
    }

    /** 256비트 난수, URL에 그대로 넣을 수 있게 base64url(패딩 없음) */
    private static String newAccessToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 저장된 해시와 비교. 길이가 같은 hex끼리 상수 시간으로 비교한다 */
    private static boolean matches(String storedHash, String accessToken) {
        if (storedHash == null || accessToken == null || accessToken.isEmpty()) return false;
        return MessageDigest.isEqual(storedHash.getBytes(StandardCharsets.US_ASCII),
                sha256(accessToken).getBytes(StandardCharsets.US_ASCII));
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 탈퇴한 회원이 요청한 점검 기록은 도메인의 기록이라 남기되(같은 도메인을 인증한 다른 회원이 본다)
     * 요청자를 지우고 공유 링크를 끊는다 (ADR 0008)
     */
    @EventListener
    public void onWithdrawn(MemberWithdrawn event) {
        scans.anonymizeRequestedBy(event.memberId());
    }
}
