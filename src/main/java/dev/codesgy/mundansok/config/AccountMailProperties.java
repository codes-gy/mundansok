package dev.codesgy.mundansok.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 계정 메일 발송 설정 (ADR 0007). SMTP 서버 주소 · 계정은 Spring Boot의 spring.mail.* 로 넣는다.
 *
 * @param enabled  true면 SMTP로 실제 발송(SmtpAccountMailer), false면 보내지 않고 로그만 남긴다(LoggingAccountMailer)
 * @param from     보내는 사람 주소
 * @param logLinks 개발용: 메일을 끈 상태에서 링크 원문을 로그에 남길지. 링크를 가진 사람이 계정을 가져갈 수 있어 운영에서는 false
 */
@ConfigurationProperties("mundansok.mail")
public record AccountMailProperties(@DefaultValue("false") boolean enabled, @DefaultValue("no-reply@localhost") String from,
        @DefaultValue("false") boolean logLinks) {}
