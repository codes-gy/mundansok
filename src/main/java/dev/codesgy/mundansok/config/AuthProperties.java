package dev.codesgy.mundansok.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 회원 인증 설정 (ADR 0005 · 0007 · 0009).
 *
 * @param linkBaseUrl       메일 링크가 가리킬 화면 주소 (끝에 /reset-password#token=... · /verify-email#token=... 이 붙는다)
 * @param login             로그인 점진적 지연
 * @param signup            가입 요청 제한
 * @param passwordReset     비밀번호 재설정
 * @param emailVerification 가입 이메일 확인
 */
@ConfigurationProperties("mundansok.auth")
public record AuthProperties(@DefaultValue("http://localhost:3000") String linkBaseUrl, @DefaultValue Login login,
        @DefaultValue Signup signup, @DefaultValue PasswordReset passwordReset,
        @DefaultValue EmailVerification emailVerification) {

    /**
     * 로그인 점진적 지연. 세 가지 키로 따로 센다 — (이메일, IP) 쌍 · 이메일 전체 · IP 전체.
     * 각각 정한 횟수까지는 바로 시도하고, 그 뒤로는 baseDelay부터 두 배씩(최대 maxDelay) 기다려야 다음 시도를 받는다
     *
     * @param freeAttempts      같은 (이메일, IP)에서 바로 시도할 수 있는 횟수. 공격자 한 곳이 주인 계정을 잠그지 못하게 쌍으로 센다
     * @param freeAttemptsPerEmail 여러 IP에서 한 계정을 찌르는 경우를 위한 이메일 전체 횟수
     * @param freeAttemptsPerIp 한 IP에서 여러 계정을 돌아가며 찌르는 경우를 위한 IP 전체 횟수
     * @param baseDelay         첫 지연
     * @param maxDelay          지연 상한
     * @param window            마지막 지연이 끝나고 이만큼 시도가 없으면 기록을 잊는다
     */
    public record Login(@DefaultValue("5") int freeAttempts, @DefaultValue("20") int freeAttemptsPerEmail,
            @DefaultValue("30") int freeAttemptsPerIp, @DefaultValue("5s") Duration baseDelay,
            @DefaultValue("15m") Duration maxDelay, @DefaultValue("15m") Duration window) {}

    /**
     * @param maxPerIp 같은 IP에서 window 안에 받을 가입 요청 수 (넘으면 429). 가입마다 메일이 나가므로 메일 폭탄 · 대량 가입을 막는다
     * @param window   가입 요청을 세는 기간
     */
    public record Signup(@DefaultValue("10") int maxPerIp, @DefaultValue("1h") Duration window) {}

    /**
     * @param tokenTtl      재설정 링크 유효 시간
     * @param maxRequests   같은 이메일로 requestWindow 안에 보낼 수 있는 재설정 메일 수 (넘으면 조용히 보내지 않는다)
     * @param requestWindow 재설정 요청을 세는 기간
     */
    public record PasswordReset(@DefaultValue("30m") Duration tokenTtl, @DefaultValue("3") int maxRequests,
            @DefaultValue("1h") Duration requestWindow) {}

    /**
     * @param tokenTtl      가입 확인 링크 유효 시간
     * @param maxRequests   같은 이메일로 requestWindow 안에 보낼 수 있는 확인 · 이미 가입 안내 메일 수 (넘으면 조용히 보내지 않는다)
     * @param requestWindow 메일 요청을 세는 기간
     */
    public record EmailVerification(@DefaultValue("24h") Duration tokenTtl, @DefaultValue("3") int maxRequests,
            @DefaultValue("1h") Duration requestWindow) {}
}
