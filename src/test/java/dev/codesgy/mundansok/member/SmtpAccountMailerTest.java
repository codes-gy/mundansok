package dev.codesgy.mundansok.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.icegreen.greenmail.configuration.GreenMailConfiguration;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;
import dev.codesgy.mundansok.config.AccountMailProperties;
import jakarta.mail.internet.MimeMessage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * 메일을 켜면(mundansok.mail.enabled=true) 계정 메일이 SMTP로 나간다.
 * 실제 메일 서버 대신 테스트 안에서 띄운 GreenMail(127.0.0.1:26251)이 받는다 — 밖으로는 한 통도 나가지 않는다
 */
@SpringBootTest(properties = {
        "mundansok.mail.enabled=true",
        "mundansok.mail.from=no-reply@mundansok.test",
        "mundansok.auth.link-base-url=https://app.mundansok.test",
        "spring.mail.host=127.0.0.1",
        "spring.mail.port=26251",
        "spring.mail.properties.mail.smtp.auth=false",
        "spring.mail.properties.mail.smtp.starttls.enable=false",
})
class SmtpAccountMailerTest {

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(new ServerSetup(26251, "127.0.0.1", ServerSetup.PROTOCOL_SMTP))
            .withConfiguration(GreenMailConfiguration.aConfig().withDisabledAuthentication());

    @Autowired
    MemberService members;

    @Autowired
    AccountMailer mailer;

    @Test
    void 메일을_켜면_SMTP_구현이_쓰인다() {
        assertThat(mailer).isInstanceOf(SmtpAccountMailer.class);
    }

    @Test
    void 가입하면_확인_링크가_담긴_메일이_SMTP로_간다() throws Exception {
        String email = "smtp-" + System.nanoTime() + "@example.com";
        members.signup(email, "correct-horse-42", "198.51.100.20");

        // 메일은 커밋 뒤 별도 스레드에서 보낸다(응답 시간으로 가입 여부를 알 수 없게)
        assertThat(greenMail.waitForIncomingEmail(10_000, 1)).isTrue();
        MimeMessage message = greenMail.getReceivedMessagesForDomain("example.com")[0];
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(email);
        assertThat(message.getFrom()[0].toString()).isEqualTo("no-reply@mundansok.test");
        assertThat(message.getSubject()).contains("이메일");
        String body = (String) message.getContent();
        assertThat(body).contains("https://app.mundansok.test/verify-email#token=");
    }

    @Test
    void 자동_점검_알림에_새_항목과_수신_거부_링크를_담아_보낸다() throws Exception {
        greenMail.purgeEmailFromAllMailboxes();
        mailer.sendScanAlert("alert@example.com", new ScanAlertMail("shop.example.com", List.of("Git 저장소 노출"),
                "인증서가 9일 뒤 만료됩니다", "https://app.mundansok.test/scans/1", "https://app.mundansok.test/unsubscribe#token=abc"));

        MimeMessage message = greenMail.getReceivedMessages()[0];
        assertThat(message.getSubject()).contains("shop.example.com");
        assertThat((String) message.getContent()).contains("- Git 저장소 노출", "인증서가 9일 뒤 만료됩니다",
                "https://app.mundansok.test/scans/1", "https://app.mundansok.test/unsubscribe#token=abc");
    }

    @Test
    void 메일_서버에_연결하지_못한_실패는_확실히_나가지_않은_것으로_본다() {
        JavaMailSenderImpl closed = new JavaMailSenderImpl();
        closed.setHost("127.0.0.1");
        closed.setPort(26259);
        SmtpAccountMailer unreachable = new SmtpAccountMailer(closed, new AccountMailProperties(true, "a@mundansok.test", false));
        assertThatThrownBy(() -> unreachable.sendAlreadyRegistered("x@example.com", "l", "r"))
                .isInstanceOfSatisfying(MailSendException.class, e -> assertThat(SmtpAccountMailer.neverDelivered(e)).isTrue());
    }

    @Test
    void 본문을_받은_뒤_답_없이_끊기면_나갔을_수_있다고_본다() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> dropAfterBody(server));
            JavaMailSenderImpl dropping = new JavaMailSenderImpl();
            dropping.setHost("127.0.0.1");
            dropping.setPort(server.getLocalPort());
            SmtpAccountMailer mailer = new SmtpAccountMailer(dropping, new AccountMailProperties(true, "a@mundansok.test", false));
            assertThatThrownBy(() -> mailer.sendAlreadyRegistered("x@example.com", "l", "r"))
                    .isInstanceOfSatisfying(MailSendException.class, e -> assertThat(SmtpAccountMailer.neverDelivered(e)).isFalse());
        }
    }

    /** 본문까지 받고 답하지 않은 채 끊는 SMTP 서버. 보낸 쪽은 전달됐는지 알 수 없다 */
    private static void dropAfterBody(ServerSocket server) {
        try (Socket client = server.accept()) {
            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = client.getOutputStream();
            out.write("220 test\r\n".getBytes(StandardCharsets.US_ASCII));
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                boolean data = line.equals("DATA");
                out.write((data ? "354 go\r\n" : "250 ok\r\n").getBytes(StandardCharsets.US_ASCII));
                if (!data) continue;
                while (!".".equals(in.readLine())) {
                    // 본문을 끝까지 읽는다
                }
                return;
            }
        } catch (IOException e) {
            // 테스트가 끝나며 닫혔다
        }
    }

    @Test
    void 재설정을_요청하면_재설정_링크가_SMTP로_간다() throws Exception {
        String email = "smtp-reset-" + System.nanoTime() + "@example.com";
        members.signup(email, "correct-horse-42", "198.51.100.21");
        assertThat(greenMail.waitForIncomingEmail(10_000, 1)).isTrue();
        greenMail.purgeEmailFromAllMailboxes();

        members.requestPasswordReset(email);
        assertThat(greenMail.waitForIncomingEmail(10_000, 1)).isTrue();
        MimeMessage message = greenMail.getReceivedMessages()[0];
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(email);
        assertThat((String) message.getContent()).contains("https://app.mundansok.test/reset-password#token=");
    }
}
