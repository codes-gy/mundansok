package dev.codesgy.mundansok.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 도메인 소유 인증 설정.
 *
 * @param verificationTtl 소유 인증이 유효한 기간. 지나면 점검을 요청할 때 TXT 레코드를 다시 확인한다
 */
@ConfigurationProperties("mundansok.domain")
public record DomainProperties(@DefaultValue("24h") Duration verificationTtl) {}
