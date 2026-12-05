package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.config.AccountMailProperties;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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

    private void send(String to, String subject, String text) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text);
        sender.send(message);
    }
}
