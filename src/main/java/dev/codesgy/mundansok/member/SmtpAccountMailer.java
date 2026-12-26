package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.config.AccountMailProperties;
import java.time.Duration;
import java.util.Arrays;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * SMTP로 계정 메일을 보낸다 (mundansok.mail.enabled=true). 서버 주소 · 계정은 spring.mail.* (SMTP_HOST 등 환경변수).
 * 본문은 일반 텍스트 — 링크 외에 사용자 입력을 넣지 않아 HTML 이스케이프 문제가 없다
 */
@Component
@ConditionalOnProperty(name = "mundansok.mail.enabled", havingValue = "true")
public class SmtpAccountMailer implements AccountMailer {

    private final JavaMailSender sender;
    private final String from;

    public SmtpAccountMailer(JavaMailSender sender, AccountMailProperties properties) {
        this.sender = sender;
        this.from = properties.from();
    }

    @Override
    public void sendPasswordReset(String email, String link, Duration validFor) {
        send(email, "[문단속] 비밀번호 재설정 링크", """
                문단속 비밀번호 재설정을 요청하셨어요.
                아래 링크에서 새 비밀번호를 정해 주세요. 링크는 %d분 동안 한 번만 쓸 수 있어요.

                %s

                요청하지 않았다면 이 메일은 무시해도 돼요. 비밀번호는 바뀌지 않아요.
                """.formatted(validFor.toMinutes(), link));
    }

    @Override
    public void sendEmailVerification(String email, String link, Duration validFor) {
        send(email, "[문단속] 가입 이메일을 확인해 주세요", """
                문단속에 가입해 주셔서 고마워요.
                아래 링크를 누르면 이메일 확인이 끝나고 도메인을 등록 · 점검할 수 있어요. 링크는 %d시간 동안 쓸 수 있어요.

                %s

                가입하지 않았다면 이 메일은 무시해도 돼요.
                """.formatted(validFor.toHours(), link));
    }

    @Override
    public void sendAlreadyRegistered(String email, String loginLink, String resetLink) {
        send(email, "[문단속] 이미 가입된 이메일이에요", """
                이 이메일로 문단속 가입 요청이 들어왔는데, 이미 가입된 이메일이에요.

                로그인: %s
                비밀번호가 기억나지 않으면: %s

                직접 요청하지 않았다면 이 메일은 무시해도 돼요. 계정은 바뀌지 않았어요.
                """.formatted(loginLink, resetLink));
    }

    @Override
    public void sendScanAlert(String email, ScanAlertMail mail) {
        StringBuilder news = new StringBuilder();
        if (!mail.newHighTitles().isEmpty()) {
            news.append("새로 찾은 높음 항목:\n");
            mail.newHighTitles().forEach(title -> news.append("- ").append(title).append('\n'));
        }
        if (mail.certificate() != null) news.append("인증서: ").append(mail.certificate()).append('\n');
        send(email, "[문단속] " + mail.domain() + " 자동 점검에서 확인할 것이 있어요", """
                %s 자동 점검에서 확인할 것을 찾았어요.

                %s
                자세한 내용과 고치는 방법(로그인 필요):
                %s

                이 메일은 매주 자동 점검을 켠 도메인에만 보내요.
                더 받지 않으려면 아래 링크에서 끌 수 있어요(로그인하지 않아도 돼요).
                %s
                """.formatted(mail.domain(), news, mail.resultLink(), mail.unsubscribeLink()));
    }

    /**
     * 메일 서버에 연결하거나 로그인하지 못해 확실히 나가지 않은 실패인지. 이때만 다시 보내도 두 통이 되지 않는다.
     * JavaMailSenderImpl은 연결에 실패하면 그 예외를 cause와 메일별 실패 양쪽에 담는다.
     * cause가 있는지만 보면 안 된다. 다 보낸 뒤 연결을 닫다가 실패해도 cause를 담아 던진다
     */
    public static boolean neverDelivered(MailException e) {
        if (e instanceof MailAuthenticationException) return true;
        return e instanceof MailSendException failure && failure.getCause() != null
                && Arrays.asList(failure.getMessageExceptions()).contains(failure.getCause());
    }

    private void send(String to, String subject, String text) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text);
        sender.send(message);
    }
}
