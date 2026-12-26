package dev.codesgy.mundansok.schedule;

import dev.codesgy.mundansok.check.Severity;
import dev.codesgy.mundansok.check.TlsCheck;
import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.config.AccountMailProperties;
import dev.codesgy.mundansok.config.AuthProperties;
import dev.codesgy.mundansok.config.ScheduleProperties;
import dev.codesgy.mundansok.domain.DomainOwnership;
import dev.codesgy.mundansok.domain.DomainService;
import dev.codesgy.mundansok.member.AccountMailer;
import dev.codesgy.mundansok.member.Member;
import dev.codesgy.mundansok.member.MemberRepository;
import dev.codesgy.mundansok.member.MemberWithdrawn;
import dev.codesgy.mundansok.member.ScanAlertMail;
import dev.codesgy.mundansok.member.SmtpAccountMailer;
import dev.codesgy.mundansok.scan.Finding;
import dev.codesgy.mundansok.scan.FindingRepository;
import dev.codesgy.mundansok.scan.Scan;
import dev.codesgy.mundansok.scan.ScanRepository;
import dev.codesgy.mundansok.scan.ScanStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 끝난 자동 점검에서 알릴 것(새 높음 항목, 인증서 만료 임박)을 찾아, 자동 점검을 켠 회원에게 메일을 보낸다 (ADR 0011).
 * 점검마다 한 번만 따지고(scan.alert_checked_at) 알림마다 한 서버만 보낸다(scan_alert.status). 둘 다 조건부 UPDATE로 차지한다
 */
@Service
public class ScanAlertService {

    private static final Logger log = LoggerFactory.getLogger(ScanAlertService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Limit BATCH = Limit.of(50);
    private static final int MAX_ATTEMPTS = 5;

    private final ScanAlertRepository alerts;
    private final ScanRepository scans;
    private final FindingRepository findings;
    private final DomainService domains;
    private final MemberRepository members;
    private final AccountMailer mailer;
    private final AccountMailProperties mailProperties;
    private final ScheduleProperties properties;
    private final String linkBase;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ScanAlertService(ScanAlertRepository alerts, ScanRepository scans, FindingRepository findings, DomainService domains,
            MemberRepository members, AccountMailer mailer, AccountMailProperties mailProperties, ScheduleProperties properties,
            AuthProperties auth, TransactionTemplate tx, Clock clock) {
        this.alerts = alerts;
        this.scans = scans;
        this.findings = findings;
        this.domains = domains;
        this.members = members;
        this.mailer = mailer;
        this.mailProperties = mailProperties;
        this.properties = properties;
        this.linkBase = auth.linkBaseUrl().replaceAll("/+$", "");
        this.tx = tx;
        this.clock = clock;
    }

    /** 점검에서 알릴 내용. 둘 다 비면 메일을 보내지 않는다 */
    private record News(List<String> newHighTitles, String certificate) {

        boolean isEmpty() {
            return newHighTitles.isEmpty() && certificate == null;
        }
    }

    /** 아직 따지지 않은 자동 점검마다 받을 회원 수만큼 알림을 만든다 */
    public void createAlerts() {
        for (Long scanId : scans.findIdsAwaitingAlertCheck(ScanStatus.DONE, BATCH)) {
            try {
                tx.executeWithoutResult(status -> createAlerts(scanId));
            } catch (RuntimeException e) {
                // 한 점검이 계속 실패해도 뒤 점검의 알림은 막지 않는다
                log.error("점검의 알림을 만들지 못했습니다. 다음 차례에 다시 합니다: scanId={}", scanId, e);
            }
        }
    }

    private void createAlerts(Long scanId) {
        Instant now = clock.instant();
        if (scans.markAlertChecked(scanId, now) == 0) return; // 다른 서버가 맡았다
        // 메일이 꺼져 있으면 만들지 않는다. 쌓아 두면 나중에 메일을 켰을 때 지난 알림이 한꺼번에 나간다
        if (!mailProperties.enabled()) return;
        Scan scan = scans.findById(scanId).orElseThrow();
        if (newsOf(scan).isEmpty()) return;
        domains.weeklyScanOwners(scan.getDomainId()).stream()
                .filter(ownership -> domains.wasVerifiedAt(ownership, scan.getCreatedAt()))
                .forEach(ownership -> alerts.save(new ScanAlert(scanId, ownership.getMemberId(), now)));
    }

    private News newsOf(Scan scan) {
        List<Finding> found = findings.findByScanId(scan.getId());
        Set<String> before = scans.findFirstByDomainIdAndScheduledTrueAndStatusAndIdLessThanOrderByIdDesc(
                        scan.getDomainId(), ScanStatus.DONE, scan.getId())
                .map(previous -> highTitles(findings.findByScanId(previous.getId())))
                .orElse(Set.of());
        List<String> newHigh = highTitles(found).stream().filter(title -> !before.contains(title)).sorted().toList();
        String certificate = found.stream().filter(finding -> finding.getTitle().equals(TlsCheck.EXPIRING_SOON))
                .map(Finding::getDetail).findFirst().orElse(null);
        return new News(newHigh, certificate);
    }

    private static Set<String> highTitles(List<Finding> findings) {
        return findings.stream().filter(finding -> finding.getSeverity() == Severity.HIGH).map(Finding::getTitle)
                .collect(Collectors.toSet());
    }

    /** 보낼 차례인 알림을 하나씩 맡아 보낸다 */
    public void sendAlerts() {
        for (Long alertId : alerts.findDueIds(clock.instant(), BATCH)) {
            try {
                claimAndSend(alertId);
            } catch (RuntimeException e) {
                log.error("점검 알림을 처리하지 못했습니다: alertId={}", alertId, e);
            }
        }
    }

    private void claimAndSend(Long alertId) {
        String token = newToken();
        Integer claimed = tx.execute(status -> alerts.claim(alertId, sha256(token), clock.instant()));
        if (claimed == null || claimed == 0) return; // 다른 서버가 맡았다
        send(alertId, token);
    }

    private record Letter(String email, ScanAlertMail mail) {}

    private void send(Long alertId, String token) {
        // 맡은 뒤 커밋했으므로, 여기서부터는 어떤 식으로 실패해도 같은 메일이 두 번 나가지 않는다
        Optional<Letter> letter = tx.execute(status -> write(alertId, token));
        if (letter == null || letter.isEmpty()) {
            update(alertId, ScanAlert::skipped);
            return;
        }
        try {
            mailer.sendScanAlert(letter.get().email(), letter.get().mail());
        } catch (RuntimeException e) {
            update(alertId, alert -> {
                if (e instanceof MailException failure && SmtpAccountMailer.neverDelivered(failure) && alert.getAttempts() < MAX_ATTEMPTS) {
                    alert.retryAt(clock.instant().plus(properties.mailRetryAfter()));
                } else {
                    alert.failed();
                }
            });
            log.error("점검 알림 메일을 보내지 못했습니다: alertId={}", alertId, e);
            return;
        }
        update(alertId, alert -> alert.sent(clock.instant()));
    }

    /** 보내기 직전의 설정으로 쓴다. 그사이 껐거나 탈퇴했으면 비어 있다 */
    private Optional<Letter> write(Long alertId, String token) {
        return alerts.findById(alertId).flatMap(alert -> {
            Scan scan = scans.findById(alert.getScanId()).orElseThrow();
            Optional<DomainOwnership> ownership = domains.findOwnership(scan.getDomainId(), alert.getMemberId())
                    .filter(DomainOwnership::isWeeklyScan)
                    .filter(o -> domains.wasVerifiedAt(o, scan.getCreatedAt()));
            Optional<Member> member = members.findById(alert.getMemberId());
            if (ownership.isEmpty() || member.isEmpty()) return Optional.empty();
            String domain = ownership.get().getDomain().getName();
            News news = newsOf(scan);
            return Optional.of(new Letter(member.get().getEmail(), new ScanAlertMail(domain, news.newHighTitles(),
                    news.certificate(), linkBase + "/scans/" + scan.getId() + "?domain=" + domain,
                    linkBase + "/unsubscribe#token=" + token)));
        });
    }

    private void update(Long alertId, Consumer<ScanAlert> change) {
        tx.executeWithoutResult(status -> alerts.findById(alertId).ifPresent(change));
    }

    /** 메일의 수신 거부 링크. 로그인하지 않아도 그 도메인의 자동 점검과 알림을 끈다. 꺼진 도메인 이름을 돌려준다 */
    @Transactional
    public String unsubscribe(String token) {
        ScanAlert alert = alerts.findByUnsubscribeTokenHash(sha256(token)).orElseThrow(ScanAlertService::invalidToken);
        Scan scan = scans.findById(alert.getScanId()).orElseThrow(ScanAlertService::invalidToken);
        return domains.setWeeklyScan(scan.getDomainId(), alert.getMemberId(), false).getDomain().getName();
    }

    private static ApiException invalidToken() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_UNSUBSCRIBE_TOKEN",
                "수신 거부 링크가 올바르지 않아요. 로그인한 뒤 내 도메인에서 끌 수 있어요");
    }

    /** 탈퇴하면 그 회원의 알림과 발송 기록을 지운다 (ADR 0008) */
    @EventListener
    public void onWithdrawn(MemberWithdrawn event) {
        alerts.deleteByMemberId(event.memberId());
    }

    /** 256비트 난수, URL에 넣을 수 있게 base64url(패딩 없음) */
    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
