package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.config.AuthProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 가입 · 로그인 확인 · 비밀번호 재설정. 세션을 만들고 끊는 일은 api.LoginSessions가 한다 */
@Service
public class MemberService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final MemberRepository members;
    private final PasswordResetTokenRepository resetTokens;
    private final PasswordEncoder passwordEncoder;
    private final PasswordResetMailer mailer;
    private final AuthProperties properties;
    private final Clock clock;
    private final AttemptLimiter loginByEmail;
    private final AttemptLimiter loginByIp;
    private final AttemptLimiter resetByEmail;
    /** 없는 이메일로 로그인해도 비밀번호 비교에 비슷한 시간이 걸리게 할 때 쓰는 해시 */
    private final String dummyHash;

    public MemberService(MemberRepository members, PasswordResetTokenRepository resetTokens, PasswordEncoder passwordEncoder,
            PasswordResetMailer mailer, AuthProperties properties, Clock clock) {
        this.members = members;
        this.resetTokens = resetTokens;
        this.passwordEncoder = passwordEncoder;
        this.mailer = mailer;
        this.properties = properties;
        this.clock = clock;
        AuthProperties.Login login = properties.login();
        this.loginByEmail = new AttemptLimiter(login.maxFailures(), login.lockDuration(), clock);
        this.loginByIp = new AttemptLimiter(login.maxFailuresPerIp(), login.lockDuration(), clock);
        AuthProperties.PasswordReset reset = properties.passwordReset();
        this.resetByEmail = new AttemptLimiter(reset.maxRequests(), reset.requestWindow(), clock);
        this.dummyHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    @Transactional
    public Member signup(String rawEmail, String password) {
        String email = EmailAddresses.normalize(rawEmail);
        PasswordPolicy.check(password, email);
        if (members.findByEmail(email).isPresent()) throw emailTaken();
        try {
            return members.saveAndFlush(new Member(email, passwordEncoder.encode(password), clock.instant()));
        } catch (DataIntegrityViolationException e) {
            // 같은 이메일 가입이 동시에 들어온 경우
            throw emailTaken();
        }
    }

    /**
     * 이메일 · 비밀번호를 확인한다. 이메일이 없어도 틀린 비밀번호와 같은 오류 · 비슷한 시간으로 답해 가입 여부를 알려 주지 않는다.
     * 이메일별 · IP별로 실패를 세어 넘으면 비밀번호를 보지 않고 429로 막는다 (무차별 대입 방지)
     */
    @Transactional(readOnly = true)
    public MemberPrincipal authenticate(String rawEmail, String password, String clientIp) {
        String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase(java.util.Locale.ROOT);
        String emailKey = "email:" + email;
        String ipKey = "ip:" + clientIp;
        // 확인과 세기를 한 번에: 동시에 보낸 요청도 한도만큼만 비밀번호 비교까지 간다 (AttemptLimiter.tryAcquire)
        Optional<Duration> blocked = loginByEmail.tryAcquire(emailKey);
        if (blocked.isEmpty()) {
            blocked = loginByIp.tryAcquire(ipKey);
            if (blocked.isPresent()) loginByEmail.release(emailKey);
        }
        if (blocked.isPresent()) {
            long minutes = blocked.get().toMinutes() + 1;
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_TOO_MANY_ATTEMPTS",
                    "로그인에 여러 번 실패했어요. " + minutes + "분 뒤에 다시 시도하거나 비밀번호를 재설정해 주세요");
        }

        Optional<Member> member = members.findByEmail(email);
        String hash = member.map(Member::getPasswordHash).orElse(dummyHash);
        boolean matches = password != null && passwordEncoder.matches(password, hash);
        if (member.isEmpty() || !matches) {
            // 실패는 tryAcquire에서 이미 셌다
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 맞지 않아요");
        }
        loginByEmail.reset(emailKey);
        loginByIp.release(ipKey);
        return member.get().toPrincipal();
    }

    @Transactional(readOnly = true)
    public Optional<Member> find(Long id) {
        return members.findById(id);
    }

    /**
     * 재설정 링크를 보낸다. 가입하지 않은 이메일 · 요청 한도를 넘은 경우에도 호출한 쪽에는 똑같이 성공으로 보인다.
     * 새 링크를 보내면 예전 링크는 못 쓴다
     */
    @Transactional
    public void requestPasswordReset(String rawEmail) {
        String email = EmailAddresses.normalize(rawEmail);
        String key = "reset:" + email;
        if (resetByEmail.tryAcquire(key).isPresent()) return;

        members.findByEmail(email).ifPresent(member -> {
            resetTokens.deleteUnusedByMemberId(member.getId());
            String token = newToken();
            Instant now = clock.instant();
            Duration ttl = properties.passwordReset().tokenTtl();
            resetTokens.save(new PasswordResetToken(member.getId(), sha256(token), now, now.plus(ttl)));
            String link = properties.passwordReset().linkBaseUrl().replaceAll("/+$", "") + "/reset-password#token=" + token;
            mailer.send(member.getEmail(), link, ttl);
        });
    }

    /** 토큰이 유효하면 비밀번호를 바꾸고 회원을 돌려준다(호출한 쪽이 기존 세션을 끊는다). 토큰은 한 번만 쓸 수 있다 */
    @Transactional
    public MemberPrincipal confirmPasswordReset(String token, String newPassword) {
        Instant now = clock.instant();
        PasswordResetToken reset = (token == null || token.isBlank() ? Optional.<PasswordResetToken>empty()
                : resetTokens.findByTokenHash(sha256(token)))
                .filter(t -> t.usableAt(now))
                .orElseThrow(MemberService::invalidResetToken);
        Member member = members.findById(reset.getMemberId())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RESET_TOKEN", "재설정 링크가 올바르지 않아요"));
        PasswordPolicy.check(newPassword, member.getEmail());

        // "쓸 수 있나 확인 → 사용 표시"를 나누면 같은 토큰으로 동시에 보낸 요청이 모두 확인을 통과한다.
        // 아직 안 쓴 토큰일 때만 바꾸는 조건부 UPDATE로 한 요청만 차지하게 한다 (뒤 요청은 앞 요청이 커밋한 뒤 0행)
        if (resetTokens.markUsedIfUnused(reset.getId(), now) == 0) throw invalidResetToken();
        member.changePassword(passwordEncoder.encode(newPassword), now);
        resetTokens.deleteUnusedByMemberId(member.getId());
        // 메일함에 접근할 수 있는 주인이 바꾼 것이니 잠금도 풀어 준다
        loginByEmail.reset("email:" + member.getEmail());
        return member.toPrincipal();
    }

    private static ApiException invalidResetToken() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RESET_TOKEN", "재설정 링크가 만료됐거나 이미 사용됐어요. 다시 요청해 주세요");
    }

    private static ApiException emailTaken() {
        return new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "이미 가입한 이메일이에요. 로그인하거나 비밀번호를 재설정해 주세요");
    }

    /** 256비트 난수, URL에 넣을 수 있게 base64url(패딩 없음) */
    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
