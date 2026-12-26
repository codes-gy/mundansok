package dev.codesgy.mundansok.schedule;

import static dev.codesgy.mundansok.support.Members.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.codesgy.mundansok.check.TlsCheck;
import dev.codesgy.mundansok.member.MemberWithdrawn;
import dev.codesgy.mundansok.support.FakeAccountMailer;
import dev.codesgy.mundansok.support.FakeAccountMailer.Alert;
import dev.codesgy.mundansok.support.FakeDnsResolver;
import dev.codesgy.mundansok.support.FakeHttpProbe;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.Members;
import dev.codesgy.mundansok.support.TestRows;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

/** 매주 자동 점검과 메일 알림(FR-14). 스케줄러는 끄고(build.gradle.kts) 한 바퀴씩 직접 돌린다. 메일은 가짜로 모으기만 한다 */
@SpringBootTest(properties = {"mundansok.mail.enabled=true", "spring.mail.host=127.0.0.1",
        "mundansok.auth.link-base-url=https://app.mundansok.test"})
@Import(FakeNetwork.class)
class WeeklyScanTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    WeeklyScanStarter starter;

    @Autowired
    ScanAlertService alerts;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakeAccountMailer mailer;

    @Autowired
    FakeDnsResolver dns;

    @Autowired
    FakeHttpProbe probe;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate tx;

    MockMvc mvc;
    String name;
    String email;
    Long owner;
    Long domainId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        name = "weekly-" + System.nanoTime() + ".example.com";
        email = name.replace(".example.com", "@example.com");
        owner = Members.create(jdbc, email);
        domainId = TestRows.verifiedDomain(jdbc, name, owner);
    }

    /** 다른 테스트가 만든 예약, 알림이 다음 테스트에 섞이지 않게 비운다 */
    @AfterEach
    void cleanUp() {
        jdbc.update("UPDATE domain SET next_auto_scan_at = NULL");
        jdbc.update("DELETE FROM scan_alert");
        jdbc.update("UPDATE scan SET alert_checked_at = CURRENT_TIMESTAMP WHERE scheduled = TRUE");
        mailer.failWith(null);
        dns.clear();
        probe.clear();
    }

    private ResultActions weekly(Long memberId, boolean enabled) throws Exception {
        return mvc.perform(put("/api/domains/{id}/weekly-scan", domainId).with(as(memberId))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":" + enabled + "}"));
    }

    private void due() {
        jdbc.update("UPDATE domain SET next_auto_scan_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(60)), domainId);
    }

    private Instant nextAt() {
        Timestamp next = jdbc.queryForObject("SELECT next_auto_scan_at FROM domain WHERE id = ?", Timestamp.class, domainId);
        return next == null ? null : next.toInstant();
    }

    private int scheduledScans() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM scan WHERE domain_id = ? AND scheduled = TRUE", Integer.class, domainId);
    }

    /** 끝난 자동 점검 하나와 그 결과를 바로 넣는다 */
    private Long finished(Duration ago, String... highTitles) {
        Long scanId = TestRows.scan(jdbc, domainId, "DONE", Instant.now().minus(ago));
        jdbc.update("UPDATE scan SET scheduled = TRUE, score = 50 WHERE id = ?", scanId);
        for (String title : highTitles) finding(scanId, "exposed-files", "HIGH", title, "https://" + name + "/secret-path");
        return scanId;
    }

    private void finding(Long scanId, String check, String severity, String title, String detail) {
        jdbc.update("INSERT INTO finding (scan_id, check_id, severity, title, detail, recommendation) VALUES (?, ?, ?, ?, ?, 'r')",
                scanId, check, severity, title, detail);
    }

    private void notifyAlerts() {
        alerts.createAlerts();
        alerts.sendAlerts();
    }

    private String alertStatus() {
        return jdbc.queryForObject("SELECT status FROM scan_alert WHERE member_id = ?", String.class, owner);
    }

    private static void eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > until) throw new AssertionError("시간 안에 끝나지 않았습니다");
            Thread.sleep(20);
        }
    }

    // 설정

    @Test
    void 기본은_꺼져_있고_인증한_회원이_켜면_곧_첫_점검이_잡힌다() throws Exception {
        mvc.perform(get("/api/domains").with(as(owner))).andExpect(jsonPath("$[0].weeklyScan").value(false))
                .andExpect(jsonPath("$[0].nextAutoScanAt").isEmpty());
        assertThat(nextAt()).isNull();

        weekly(owner, true).andExpect(status().isOk()).andExpect(jsonPath("$.weeklyScan").value(true))
                .andExpect(jsonPath("$.nextAutoScanAt").isNotEmpty());
        assertThat(nextAt()).isBeforeOrEqualTo(Instant.now());
        mvc.perform(get("/api/domains").with(as(owner))).andExpect(jsonPath("$[0].weeklyScan").value(true));
    }

    @Test
    void 껐다_켜도_다음_점검_시각을_앞당기지_않는다() throws Exception {
        Instant next = Instant.now().plus(Duration.ofDays(5));
        weekly(owner, true);
        jdbc.update("UPDATE domain SET next_auto_scan_at = ? WHERE id = ?", Timestamp.from(next), domainId);
        weekly(owner, false).andExpect(jsonPath("$.weeklyScan").value(false));
        weekly(owner, true);
        assertThat(nextAt()).isAfter(Instant.now().plus(Duration.ofDays(4)));
    }

    @Test
    void 소유_인증을_마치지_않았으면_켤_수_없고_끄는_것은_언제나_된다() throws Exception {
        Long other = Members.create(jdbc, "unverified-" + System.nanoTime() + "@example.com");
        weekly(other, true).andExpect(status().isNotFound());
        TestRows.verifiedDomain(jdbc, name, other, null);
        weekly(other, true).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DOMAIN_NOT_VERIFIED"));

        weekly(owner, true);
        jdbc.update("UPDATE domain_ownership SET verified_at = ? WHERE member_id = ?", Timestamp.from(Instant.now().minus(Duration.ofDays(3))), owner);
        weekly(owner, false).andExpect(status().isOk()).andExpect(jsonPath("$.weeklyScan").value(false));
        weekly(owner, true).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DOMAIN_VERIFICATION_EXPIRED"));
    }

    // 자동 점검

    @Test
    void 때가_되면_점검하고_일주일_뒤로_넘기고_새_높음_항목을_메일로_알린다() throws Exception {
        weekly(owner, true);
        probe.respond("https://" + name + "/.env", 200, Map.of(), "DB_PASSWORD=x\nAPI_KEY=y\n");

        starter.startDueScans();

        assertThat(scheduledScans()).isEqualTo(1);
        assertThat(nextAt()).isBetween(Instant.now().plus(Duration.ofDays(6)), Instant.now().plus(Duration.ofDays(8)));
        eventually(() -> jdbc.queryForObject("SELECT COUNT(*) FROM scan WHERE domain_id = ? AND status = 'DONE'", Integer.class, domainId) == 1);
        starter.startDueScans();
        assertThat(scheduledScans()).isEqualTo(1);

        notifyAlerts();
        assertThat(mailer.alertsTo(email)).singleElement().satisfies(alert -> {
            assertThat(alert.mail().domain()).isEqualTo(name);
            assertThat(alert.mail().newHighTitles()).contains("환경 변수 파일(.env) 노출");
        });
        mvc.perform(get("/api/domains/{id}/scans", domainId).with(as(owner)))
                .andExpect(jsonPath("$.scans[*].scheduled", contains(true)));
    }

    @Test
    void 아무도_켜지_않은_도메인은_점검하지_않고_예약을_지운다() throws Exception {
        weekly(owner, true);
        weekly(owner, false);
        due();
        starter.startDueScans();
        assertThat(scheduledScans()).isZero();
        assertThat(nextAt()).isNull();
    }

    @Test
    void 인증이_만료되고_TXT도_없으면_점검하지_않는다() throws Exception {
        weekly(owner, true);
        jdbc.update("UPDATE domain_ownership SET verified_at = ? WHERE member_id = ?", Timestamp.from(Instant.now().minus(Duration.ofDays(7))), owner);
        starter.startDueScans();
        assertThat(scheduledScans()).isZero();
        assertThat(nextAt()).isAfter(Instant.now().plus(Duration.ofDays(6)));

        dns.txt("_mundansok-verify." + name, "mundansok-verify=token");
        due();
        starter.startDueScans();
        assertThat(scheduledScans()).isEqualTo(1);
    }

    @Test
    void DNS_장애나_쿨다운이면_일주일을_건너뛰지_않고_한_시간_뒤에_다시_한다() throws Exception {
        weekly(owner, true);
        jdbc.update("UPDATE domain_ownership SET verified_at = ? WHERE member_id = ?", Timestamp.from(Instant.now().minus(Duration.ofDays(7))), owner);
        dns.failing(true);
        starter.startDueScans();
        assertThat(scheduledScans()).isZero();
        assertThat(nextAt()).isBetween(Instant.now().plus(Duration.ofMinutes(50)), Instant.now().plus(Duration.ofMinutes(70)));

        dns.failing(false);
        dns.txt("_mundansok-verify." + name, "mundansok-verify=token");
        TestRows.scan(jdbc, domainId, "DONE", Instant.now().minus(Duration.ofMinutes(1)));
        due();
        starter.startDueScans();
        assertThat(scheduledScans()).isZero();
        assertThat(nextAt()).isBetween(Instant.now().plus(Duration.ofMinutes(50)), Instant.now().plus(Duration.ofMinutes(70)));
    }

    // 알림 조건

    @Test
    void 지난_자동_점검에도_있던_높음_항목만_있으면_보내지_않는다() throws Exception {
        weekly(owner, true);
        finished(Duration.ofDays(7), "Git 저장소 노출");
        jdbc.update("UPDATE scan SET alert_checked_at = CURRENT_TIMESTAMP WHERE domain_id = ?", domainId);
        finished(Duration.ofMinutes(1), "Git 저장소 노출");
        notifyAlerts();
        assertThat(mailer.alertsTo(email)).isEmpty();

        finished(Duration.ZERO, "Git 저장소 노출", "SVN 저장소 노출");
        notifyAlerts();
        assertThat(mailer.alertsTo(email)).singleElement()
                .satisfies(alert -> assertThat(alert.mail().newHighTitles()).containsExactly("SVN 저장소 노출"));
    }

    @Test
    void 인증서가_14일_안에_만료되면_높음_항목이_없어도_알린다() throws Exception {
        weekly(owner, true);
        Long scanId = finished(Duration.ZERO);
        finding(scanId, "tls", "MEDIUM", TlsCheck.EXPIRING_SOON, "인증서가 9일 뒤 만료됩니다");
        notifyAlerts();
        assertThat(mailer.alertsTo(email)).singleElement().satisfies(alert -> {
            assertThat(alert.mail().certificate()).isEqualTo("인증서가 9일 뒤 만료됩니다");
            assertThat(alert.mail().newHighTitles()).isEmpty();
        });
    }

    @Test
    void 켠_회원에게만_보내고_직접_요청한_점검은_알리지_않는다() throws Exception {
        String otherEmail = "off-" + System.nanoTime() + "@example.com";
        TestRows.verifiedDomain(jdbc, name, Members.create(jdbc, otherEmail));
        weekly(owner, true);
        Long manual = TestRows.scan(jdbc, domainId, "DONE", Instant.now());
        finding(manual, "exposed-files", "HIGH", "Git 저장소 노출", "d");
        notifyAlerts();
        assertThat(mailer.alertsTo(email)).isEmpty();

        finished(Duration.ZERO, "Git 저장소 노출");
        notifyAlerts();
        assertThat(mailer.alertsTo(email)).hasSize(1);
        assertThat(mailer.alertsTo(otherEmail)).isEmpty();
    }

    // 발송

    @Test
    void 연결하지_못한_메일은_나중에_다시_보내고_다섯_번_실패하면_그만둔다() throws Exception {
        weekly(owner, true);
        finished(Duration.ZERO, "Git 저장소 노출");
        mailer.failWith(new MailAuthenticationException("인증 실패"));
        notifyAlerts();
        assertThat(alertStatus()).isEqualTo("PENDING");
        alerts.sendAlerts(); // 아직 다시 보낼 때가 아니다
        assertThat(jdbc.queryForObject("SELECT attempts FROM scan_alert WHERE member_id = ?", Integer.class, owner)).isEqualTo(1);

        for (int i = 0; i < 4; i++) {
            jdbc.update("UPDATE scan_alert SET next_attempt_at = ?", Timestamp.from(Instant.now().minusSeconds(1)));
            alerts.sendAlerts();
        }
        assertThat(alertStatus()).isEqualTo("FAILED");
    }

    @Test
    void 서버가_받았는지_알_수_없는_실패는_다시_보내지_않는다() throws Exception {
        weekly(owner, true);
        finished(Duration.ZERO, "Git 저장소 노출");
        // JavaMailSenderImpl이 메일을 보낸 뒤 연결을 닫다가 실패했을 때 던지는 모양
        mailer.failWith(new MailSendException("Failed to close server connection after message sending", new java.io.IOException("끊김")));
        notifyAlerts();
        assertThat(alertStatus()).isEqualTo("FAILED");
    }

    @Test
    void 한_점검의_알림을_만들지_못해도_다음_점검의_알림은_만든다() throws Exception {
        weekly(owner, true);
        Long broken = finished(Duration.ofDays(7), "Git 저장소 노출");
        // 이미 알림이 있으면 유니크 제약에 걸려 이 점검만 계속 실패한다
        jdbc.update("INSERT INTO scan_alert (scan_id, member_id, status, attempts, next_attempt_at, created_at)"
                + " VALUES (?, ?, 'SENT', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", broken, owner);
        Long next = finished(Duration.ZERO, "환경 변수 파일(.env) 노출");
        alerts.createAlerts();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scan_alert WHERE scan_id = ?", Integer.class, next)).isEqualTo(1);
    }

    @Test
    void 한_통이_예상하지_못한_오류로_실패해도_나머지를_보낸다() throws Exception {
        weekly(owner, true);
        String otherEmail = "other-" + email;
        Long other = Members.create(jdbc, otherEmail);
        TestRows.verifiedDomain(jdbc, name, other);
        weekly(other, true);
        finished(Duration.ZERO, "Git 저장소 노출");
        mailer.failWith(new IllegalStateException("예상하지 못한 오류"));
        notifyAlerts();
        assertThat(jdbc.queryForList("SELECT status FROM scan_alert", String.class)).containsExactly("FAILED", "FAILED");
    }

    @Test
    void 보내기_전에_끄면_보내지_않는다() throws Exception {
        weekly(owner, true);
        finished(Duration.ZERO, "Git 저장소 노출");
        alerts.createAlerts();
        weekly(owner, false);
        alerts.sendAlerts();
        assertThat(mailer.alertsTo(email)).isEmpty();
        assertThat(alertStatus()).isEqualTo("SKIPPED");
    }

    @Test
    void 메일의_수신_거부_링크로_로그인_없이_끈다() throws Exception {
        weekly(owner, true);
        finished(Duration.ZERO, "Git 저장소 노출");
        notifyAlerts();
        Alert alert = mailer.alertsTo(email).getFirst();
        assertThat(alert.mail().unsubscribeLink()).startsWith("https://app.mundansok.test/unsubscribe#token=");
        String token = alert.mail().unsubscribeLink().split("#token=")[1];
        assertThat(jdbc.queryForObject("SELECT unsubscribe_token_hash FROM scan_alert WHERE member_id = ?", String.class, owner))
                .isNotEqualTo(token);

        for (int i = 0; i < 2; i++) { // 두 번 눌러도 같다
            unsubscribe(token).andExpect(status().isOk()).andExpect(jsonPath("$.domain").value(name));
        }
        assertThat(jdbc.queryForObject("SELECT weekly_scan FROM domain_ownership WHERE member_id = ?", Boolean.class, owner)).isFalse();
        unsubscribe("wrong").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_UNSUBSCRIBE_TOKEN"));
    }

    private ResultActions unsubscribe(String token) throws Exception {
        return mvc.perform(post("/api/scan-alerts/unsubscribe").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}"));
    }

    @Test
    void 탈퇴하면_알림_기록도_지운다() throws Exception {
        weekly(owner, true);
        finished(Duration.ZERO, "Git 저장소 노출");
        alerts.createAlerts();
        tx.executeWithoutResult(status -> events.publishEvent(new MemberWithdrawn(owner)));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scan_alert WHERE member_id = ?", Integer.class, owner)).isZero();
        alerts.sendAlerts();
        assertThat(mailer.alertsTo(email)).isEmpty();
    }

    // 서버 여러 대

    @RepeatedTest(3)
    void 여러_서버가_동시에_돌아도_점검과_메일은_한_번뿐이다() throws Exception {
        weekly(owner, true);
        together(starter::startDueScans);
        assertThat(scheduledScans()).isEqualTo(1);
        jdbc.update("DELETE FROM finding WHERE scan_id IN (SELECT id FROM scan WHERE domain_id = ?)", domainId);
        jdbc.update("UPDATE scan SET alert_checked_at = CURRENT_TIMESTAMP WHERE domain_id = ?", domainId);

        finished(Duration.ZERO, "Git 저장소 노출");
        together(this::notifyAlerts);
        assertThat(mailer.alertsTo(email)).hasSize(1);
        assertThat(alertStatus()).isEqualTo("SENT");
    }

    private static void together(Runnable work) throws Exception {
        int servers = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(servers);
        try {
            List<Future<?>> running = new ArrayList<>();
            for (int i = 0; i < servers; i++) {
                running.add(pool.submit(() -> {
                    start.await();
                    work.run();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> one : running) one.get();
        } finally {
            pool.shutdownNow();
        }
    }
}
