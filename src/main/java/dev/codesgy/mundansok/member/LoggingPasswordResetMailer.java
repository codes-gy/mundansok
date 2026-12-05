package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.config.AuthProperties;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 개발용 재설정 메일: 실제로 보내지 않고 로그에 남긴다.
 * 링크를 가진 사람은 그 계정의 비밀번호를 바꿀 수 있으므로, 링크 원문은 mundansok.auth.password-reset.log-link=true일 때만 찍는다(기본 false).
 * 운영에서는 켜지 말고 실제 메일 구현으로 바꿔야 한다 (SECURITY.md)
 */
@Component
public class LoggingPasswordResetMailer implements PasswordResetMailer {

    private static final Logger log = LoggerFactory.getLogger(LoggingPasswordResetMailer.class);

    private final boolean logLink;

    public LoggingPasswordResetMailer(AuthProperties properties) {
        this.logLink = properties.passwordReset().logLink();
    }

    @Override
    public void send(String email, String link, Duration validFor) {
        if (logLink) {
            log.info("[개발용] 비밀번호 재설정 링크 ({}분 유효) to={} link={}", validFor.toMinutes(), email, link);
        } else {
            log.warn("메일 발송이 설정되지 않아 비밀번호 재설정 링크를 보내지 않았습니다 to={}", EmailAddresses.mask(email));
        }
    }
}
