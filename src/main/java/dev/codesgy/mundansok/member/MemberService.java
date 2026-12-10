package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.common.RetryAfterException;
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
import java.util.Locale;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입 · 이메일 확인 · 로그인 확인 · 비밀번호 재설정 · 탈퇴. 세션을 만들고 끊는 일은 api.LoginSessions가 한다.
 * 시도 기록은 AttemptStore(메모리 또는 Redis, ADR 0009)에 둔다
 */
@Service
public class MemberService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final MemberRepository members;
    private final PasswordResetTokenRepository resetTokens;
    private final EmailVerificationTokenRepository verificationTokens;
    private final PasswordEncoder passwordEncoder;
    private final MailOutbox mail;
    private final AuthProperties properties;
    private final Clock clock;
    private final AttemptStore attempts;
    private final ApplicationEventPublisher events;
    private final AttemptPolicy loginPerPair;
    private final AttemptPolicy loginPerEmail;
    private final AttemptPolicy loginPerIp;
    private final AttemptPolicy signupPerIp;
    private final AttemptPolicy resetMails;
    private final AttemptPolicy verificationMails;
    /** 없는 이메일로 로그인해도 비밀번호 비교에 비슷한 시간이 걸리게 할 때 쓰는 해시 */
    private final String dummyHash;

    public MemberService(MemberRepository members, PasswordResetTokenRepository resetTokens,
            EmailVerificationTokenRepository verificationTokens, PasswordEncoder passwordEncoder, MailOutbox mail,
            AuthProperties properties, Clock clock, AttemptStore attempts, ApplicationEventPublisher events) {
        this.members = members;
        this.resetTokens = resetTokens;
        this.verificationTokens = verificationTokens;
        this.passwordEncoder = passwordEncoder;
        this.mail = mail;
        this.properties = properties;
        this.clock = clock;
        this.attempts = attempts;
        this.events = events;
        AuthProperties.Login login = properties.login();
        this.loginPerPair = new AttemptPolicy(login.freeAttempts(), login.baseDelay(), login.maxDelay(), login.window());
        this.loginPerEmail = new AttemptPolicy(login.freeAttemptsPerEmail(), login.baseDelay(), login.maxDelay(), login.window());
        this.loginPerIp = new AttemptPolicy(login.freeAttemptsPerIp(), login.baseDelay(), login.maxDelay(), login.window());
        AuthProperties.Signup signup = properties.signup();
        this.signupPerIp = fixedWindow(signup.maxPerIp(), signup.window());
        this.resetMails = fixedWindow(properties.passwordReset().maxRequests(), properties.passwordReset().requestWindow());
        AuthProperties.EmailVerification verification = properties.emailVerification();
        this.verificationMails = fixedWindow(verification.maxRequests(), verification.requestWindow());
        this.dummyHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    /** max번까지 받고 그 뒤로는 window가 지나야 다시 받는다 (지연이 늘지 않는 고정 한도) */
    private static AttemptPolicy fixedWindow(int max, Duration window) {
        return new AttemptPolicy(max, window, window, window);
    }

    /**
     * 가입 요청. 결과는 항상 같다 — "확인 메일을 보냈어요" (ADR 0007).
     * 새 이메일이면 회원을 만들고 확인 링크를, 이미 가입한 이메일이면 회원은 그대로 두고 "이미 가입돼 있어요" 안내를 그 주소로 보낸다.
     * 응답 · 응답 시간으로 가입 여부를 알 수 없게, 두 경우 모두 BCrypt 해시를 한 번 계산하고 메일은 커밋 뒤 별도 스레드로 보낸다.
     * 같은 IP의 가입 요청은 signup.max-per-ip로 제한한다(메일 폭탄 · 대량 가입 방지)
     */
    @Transactional
    public void signup(String rawEmail, String password, String clientIp) {
        String email = EmailAddresses.normalize(rawEmail);
        PasswordPolicy.check(password, email);
        attempts.tryAcquire("signup-ip:" + clientIp, signupPerIp).ifPresent(wait -> {
            throw new RetryAfterException(HttpStatus.TOO_MANY_REQUESTS, "SIGNUP_TOO_MANY_REQUESTS",
                    "가입 요청이 너무 많아요. " + describe(wait) + " 뒤에 다시 시도해 주세요", wait);
        });
        String hash = passwordEncoder.encode(password);

        Optional<Member> existing = members.findByEmail(email);
        if (existing.isPresent()) {
            notifyAlreadyRegistered(email);
            return;
        }
        Member member;
        try {
            member = members.saveAndFlush(new Member(email, hash, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            // 같은 이메일 가입이 동시에 들어온 경우: 먼저 들어온 가입이 이겼다. 이쪽은 이미 가입한 경우와 똑같이 끝낸다
            notifyAlreadyRegistered(email);
            return;
        }
        sendVerification(member);
    }

    private void notifyAlreadyRegistered(String email) {
        if (attempts.tryAcquire("verify-mail:" + email, verificationMails).isPresent()) return;
        String base = linkBase();
        mail.send("이미 가입 안내", mailer -> mailer.sendAlreadyRegistered(email, base + "/login", base + "/reset-password"));
    }

    /** 확인 링크를 새로 만들어 보낸다. 예전 링크는 못 쓴다. 같은 이메일로 보내는 수는 email-verification.max-requests로 제한한다 */
    private void sendVerification(Member member) {
        if (attempts.tryAcquire("verify-mail:" + member.getEmail(), verificationMails).isPresent()) return;
        verificationTokens.deleteUnusedByMemberId(member.getId());
        String token = newToken();
        Instant now = clock.instant();
        Duration ttl = properties.emailVerification().tokenTtl();
        verificationTokens.save(new EmailVerificationToken(member.getId(), sha256(token), now, now.plus(ttl)));
        String link = linkBase() + "/verify-email#token=" + token;
        String email = member.getEmail();
        mail.send("가입 확인", mailer -> mailer.sendEmailVerification(email, link, ttl));
    }

    /** 로그인한 회원이 확인 메일을 다시 받는다. 이미 확인했으면 아무것도 하지 않는다 */
    @Transactional
    public void resendVerification(Long memberId) {
        members.findById(memberId).filter(member -> !member.isEmailVerified()).ifPresent(this::sendVerification);
    }

    /** 확인 링크의 토큰이 유효하면 이메일 확인을 끝낸다. 토큰은 한 번만 쓸 수 있다 */
    @Transactional
    public void confirmEmail(String token) {
        Instant now = clock.instant();
        EmailVerificationToken verification = (token == null || token.isBlank() ? Optional.<EmailVerificationToken>empty()
                : verificationTokens.findByTokenHash(sha256(token)))
                .filter(t -> t.usableAt(now))
                .orElseThrow(MemberService::invalidVerificationToken);
        if (verificationTokens.markUsedIfUnused(verification.getId(), now) == 0) throw invalidVerificationToken();
        members.findById(verification.getMemberId()).orElseThrow(MemberService::invalidVerificationToken).markEmailVerified(now);
    }

    /**
     * 이메일 · 비밀번호를 확인한다. 이메일이 없어도 틀린 비밀번호와 같은 오류 · 비슷한 시간으로 답해 가입 여부를 알려 주지 않는다.
     * 점진적 지연(ADR 0009): (이메일, IP) 쌍 · 이메일 · IP를 따로 세고, 하나라도 기다려야 하면 비밀번호를 보지 않고 429 + Retry-After.
     * 쌍으로 세기 때문에 공격자가 자기 IP에서 남의 계정을 찔러도 주인은 다른 곳에서 바로 로그인할 수 있다
     */
    @Transactional(readOnly = true)
    public MemberPrincipal authenticate(String rawEmail, String password, String clientIp) {
        String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
        String pairKey = "login:" + email + "|" + clientIp;
        String emailKey = "login-email:" + email;
        String ipKey = "login-ip:" + clientIp;
        acquireAll(pairKey, emailKey, ipKey);

        Optional<Member> member = members.findByEmail(email);
        String hash = member.map(Member::getPasswordHash).orElse(dummyHash);
        boolean matches = password != null && passwordEncoder.matches(password, hash);
        if (member.isEmpty() || !matches) {
            // 실패는 acquireAll에서 이미 셌다
            throw invalidCredentials();
        }
        attempts.reset(pairKey);
        attempts.reset(emailKey);
        attempts.release(ipKey);
        return member.get().toPrincipal();
    }

    /** 세 키를 차례로 센다. 하나라도 막히면 앞에서 센 것을 되돌리고 429 */
    private void acquireAll(String pairKey, String emailKey, String ipKey) {
        Optional<Duration> wait = attempts.tryAcquire(pairKey, loginPerPair);
        if (wait.isEmpty()) {
            wait = attempts.tryAcquire(emailKey, loginPerEmail);
            if (wait.isPresent()) {
                attempts.release(pairKey);
            } else {
                wait = attempts.tryAcquire(ipKey, loginPerIp);
                if (wait.isPresent()) {
                    attempts.release(pairKey);
                    attempts.release(emailKey);
                }
            }
        }
        if (wait.isPresent()) {
            throw new RetryAfterException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_TOO_MANY_ATTEMPTS",
                    "로그인에 여러 번 실패했어요. " + describe(wait.get()) + " 뒤에 다시 시도하거나 비밀번호를 재설정해 주세요", wait.get());
        }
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
        if (attempts.tryAcquire("reset-mail:" + email, resetMails).isPresent()) return;

        members.findByEmail(email).ifPresent(member -> {
            resetTokens.deleteUnusedByMemberId(member.getId());
            String token = newToken();
            Instant now = clock.instant();
            Duration ttl = properties.passwordReset().tokenTtl();
            resetTokens.save(new PasswordResetToken(member.getId(), sha256(token), now, now.plus(ttl)));
            String link = linkBase() + "/reset-password#token=" + token;
            String to = member.getEmail();
            mail.send("비밀번호 재설정", mailer -> mailer.sendPasswordReset(to, link, ttl));
        });
    }

    /**
     * 토큰이 유효하면 비밀번호를 바꾸고 회원을 돌려준다(호출한 쪽이 기존 세션을 끊는다). 토큰은 한 번만 쓸 수 있다.
     * 메일로 받은 링크를 썼으니 이메일 주인임도 확인된 것으로 본다
     */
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
        member.markEmailVerified(now);
        resetTokens.deleteUnusedByMemberId(member.getId());
        // 메일함에 접근할 수 있는 주인이 바꾼 것이니 이메일 전체 지연도 풀어 준다
        attempts.reset("login-email:" + member.getEmail());
        return member.toPrincipal();
    }

    /**
     * 탈퇴 (ADR 0008). 세션을 빼앗긴 경우를 생각해 비밀번호를 다시 확인한다(로그인과 같은 점진적 지연).
     * 다른 패키지가 MemberWithdrawn을 받아 소유 인증을 지우고 점검 기록을 익명으로 만든 뒤, 토큰과 회원 행을 지운다.
     * 호출한 쪽이 이 회원의 세션을 모두 끊는다
     */
    @Transactional
    public MemberPrincipal withdraw(Long memberId, String password, String clientIp) {
        Member member = members.findById(memberId).orElseThrow(MemberService::invalidCredentials);
        String pairKey = "login:" + member.getEmail() + "|" + clientIp;
        String emailKey = "login-email:" + member.getEmail();
        String ipKey = "login-ip:" + clientIp;
        acquireAll(pairKey, emailKey, ipKey);
        if (password == null || !passwordEncoder.matches(password, member.getPasswordHash())) throw invalidCredentials();
        attempts.reset(pairKey);
        attempts.release(ipKey);

        MemberPrincipal principal = member.toPrincipal();
        events.publishEvent(new MemberWithdrawn(memberId));
        resetTokens.deleteByMemberId(memberId);
        verificationTokens.deleteByMemberId(memberId);
        members.delete(member);
        members.flush();
        attempts.reset(emailKey);
        return principal;
    }

    private String linkBase() {
        return properties.linkBaseUrl().replaceAll("/+$", "");
    }

    /** 사람이 읽는 남은 시간: 1분 미만은 초, 그 이상은 분(올림) */
    private static String describe(Duration wait) {
        long seconds = Math.max(1, (wait.toMillis() + 999) / 1000);
        return seconds < 60 ? seconds + "초" : ((seconds + 59) / 60) + "분";
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 맞지 않아요");
    }

    private static ApiException invalidResetToken() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RESET_TOKEN", "재설정 링크가 만료됐거나 이미 사용됐어요. 다시 요청해 주세요");
    }

    private static ApiException invalidVerificationToken() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_TOKEN", "확인 링크가 만료됐거나 이미 사용됐어요. 로그인한 뒤 확인 메일을 다시 받아 주세요");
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
