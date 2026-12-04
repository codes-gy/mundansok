package dev.codesgy.mundansok.member;

import java.time.Duration;

/**
 * 비밀번호 재설정 링크를 회원에게 보낸다.
 * 메일 발송 인프라가 아직 없어 개발용 구현(LoggingPasswordResetMailer)만 있다.
 * TODO: 실제 메일 발송 구현(SMTP · 메일 API)을 추가하고 이 인터페이스의 빈으로 등록한다
 */
public interface PasswordResetMailer {

    void send(String email, String link, Duration validFor);
}
