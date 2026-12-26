package dev.codesgy.mundansok.member;

import java.time.Duration;

/**
 * 계정 메일을 보낸다 (ADR 0007). mundansok.mail.enabled로 SMTP 구현(SmtpAccountMailer)과 로그 구현(LoggingAccountMailer)을 고른다.
 * 직접 부르지 말고 MailOutbox를 거친다 — 커밋 뒤 별도 스레드에서 보내 응답 시간이 메일 서버에 묶이지 않게 한다
 */
public interface AccountMailer {

    void sendPasswordReset(String email, String link, Duration validFor);

    void sendEmailVerification(String email, String link, Duration validFor);

    /** 이미 가입한 이메일로 다시 가입하려 할 때. 가입 여부를 응답으로 알려 주지 않는 대신 주인에게 메일로 알린다 */
    void sendAlreadyRegistered(String email, String loginLink, String resetLink);

    /**
     * 매주 자동 점검 알림 (ADR 0011). 다른 메일과 달리 MailOutbox를 거치지 않고 schedule.ScanAlertService가 발송 기록을 남기며 부른다.
     * 보내지 못하면 org.springframework.mail.MailException
     */
    void sendScanAlert(String email, ScanAlertMail mail);
}
