package dev.codesgy.mundansok.member;

import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.configuration.GreenMailConfiguration;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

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
