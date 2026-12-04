package dev.codesgy.mundansok.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 회원 인증 설정 (ADR 0005).
 *
 * @param login         로그인 시도 제한
 * @param passwordReset 비밀번호 재설정
 */
@ConfigurationProperties("mundansok.auth")
public record AuthProperties(@DefaultValue Login login, @DefaultValue PasswordReset passwordReset) {

    /**
     * @param maxFailures      같은 이메일로 lockDuration 안에 이만큼 틀리면 그 기간이 끝날 때까지 로그인을 막는다
     * @param maxFailuresPerIp 같은 IP에서 lockDuration 안에 이만큼 틀리면 막는다 (여러 계정을 돌아가며 찔러 보는 경우)
     * @param lockDuration     실패를 세는 기간이자 막는 기간
     */
    public record Login(@DefaultValue("5") int maxFailures, @DefaultValue("30") int maxFailuresPerIp,
            @DefaultValue("15m") Duration lockDuration) {}

    /**
     * @param tokenTtl     재설정 링크 유효 시간
     * @param maxRequests  같은 이메일로 requestWindow 안에 보낼 수 있는 재설정 메일 수 (넘으면 조용히 보내지 않는다)
     * @param requestWindow 재설정 요청을 세는 기간
     * @param linkBaseUrl  재설정 링크의 화면 주소 (끝에 /reset-password#token=... 이 붙는다)
     * @param logLink      개발용: 메일 대신 로그에 링크 원문을 남길지. 운영에서는 false
     */
    public record PasswordReset(@DefaultValue("30m") Duration tokenTtl, @DefaultValue("3") int maxRequests,
            @DefaultValue("1h") Duration requestWindow, @DefaultValue("http://localhost:3000") String linkBaseUrl,
            @DefaultValue("false") boolean logLink) {}
}
