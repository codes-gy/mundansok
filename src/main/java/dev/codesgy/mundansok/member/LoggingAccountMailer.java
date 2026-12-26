package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.config.AccountMailProperties;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 메일을 끈 상태(기본, 개발용)의 구현: 보내지 않고 로그에 남긴다.
 * 링크를 가진 사람은 그 계정을 가져갈 수 있으므로 링크 원문은 mundansok.mail.log-links=true일 때만 찍는다(기본 false)
 */
@Component
@ConditionalOnProperty(name = "mundansok.mail.enabled", havingValue = "false", matchIfMissing = true)
public class LoggingAccountMailer implements AccountMailer {

    private static final Logger log = LoggerFactory.getLogger(LoggingAccountMailer.class);

    private final boolean logLinks;

    public LoggingAccountMailer(AccountMailProperties properties) {
        this.logLinks = properties.logLinks();
    }

    @Override
    public void sendPasswordReset(String email, String link, Duration validFor) {
        write("비밀번호 재설정", email, link);
    }

    @Override
    public void sendEmailVerification(String email, String link, Duration validFor) {
        write("가입 이메일 확인", email, link);
    }

    @Override
    public void sendAlreadyRegistered(String email, String loginLink, String resetLink) {
        write("이미 가입한 이메일 안내", email, resetLink);
    }

    @Override
    public void sendScanAlert(String email, ScanAlertMail mail) {
        write("자동 점검 알림", email, mail.resultLink());
    }

    private void write(String kind, String email, String link) {
        if (logLinks) {
            log.info("[개발용] {} 메일 to={} link={}", kind, email, link);
        } else {
            log.warn("메일 발송이 꺼져 있어(mundansok.mail.enabled=false) {} 메일을 보내지 않았습니다 to={}", kind, EmailAddresses.mask(email));
        }
    }
}
