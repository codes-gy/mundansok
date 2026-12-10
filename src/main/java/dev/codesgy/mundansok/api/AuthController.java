package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.member.Member;
import dev.codesgy.mundansok.member.MemberPrincipal;
import dev.codesgy.mundansok.member.MemberService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 회원가입 · 이메일 확인 · 로그인 · 비밀번호 재설정 · 탈퇴 (FR-12, ADR 0005 · 0007 · 0008). 로그아웃은 Spring Security가 POST /api/auth/logout으로 처리한다 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final MemberService members;
    private final LoginSessions sessions;

    public AuthController(MemberService members, LoginSessions sessions) {
        this.members = members;
        this.sessions = sessions;
    }

    // 길이는 서비스에서 정책으로 다시 본다. 여기서는 터무니없이 큰 입력만 막는다
    public record Credentials(@NotBlank @Size(max = 300) String email, @NotNull @Size(max = 300) String password) {}

    public record ResetRequest(@NotBlank @Size(max = 300) String email) {}

    public record ResetConfirm(@NotBlank @Size(max = 100) String token, @NotNull @Size(max = 300) String password) {}

    public record VerificationConfirm(@NotBlank @Size(max = 100) String token) {}

    public record Withdrawal(@NotNull @Size(max = 300) String password) {}

    /** emailVerified가 false면 도메인 기능을 쓸 수 없다(화면은 확인 메일 안내를 보여 준다) */
    public record MemberResponse(Long id, String email, boolean emailVerified) {}

    /** 가입 응답. 이미 가입한 이메일이어도 똑같다 (ADR 0007) */
    public record SignupResponse(String status) {}

    private MemberResponse response(MemberPrincipal principal) {
        boolean verified = members.find(principal.id()).map(Member::isEmailVerified).orElse(false);
        return new MemberResponse(principal.id(), principal.email(), verified);
    }

    /**
     * 가입 요청. 로그인시키지 않고 확인 메일만 보낸다. 이미 가입한 이메일이어도 같은 202 — 가입 여부를 응답으로 알려 주지 않는다.
     * 메일 링크로 확인한 뒤 로그인한다
     */
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SignupResponse signup(@Valid @RequestBody Credentials body, HttpServletRequest request) {
        members.signup(body.email(), body.password(), request.getRemoteAddr());
        return new SignupResponse("VERIFICATION_SENT");
    }

    @PostMapping("/login")
    public MemberResponse login(@Valid @RequestBody Credentials body, HttpServletRequest request,
            HttpServletResponse response) {
        MemberPrincipal member = members.authenticate(body.email(), body.password(), request.getRemoteAddr());
        sessions.start(member, request, response);
        return response(member);
    }

    /** 로그인한 회원. 로그인하지 않았으면 401 */
    @GetMapping("/me")
    public MemberResponse me(@AuthenticationPrincipal MemberPrincipal member, CsrfToken csrf) {
        csrf.getToken(); // 화면이 다음 POST에 쓸 XSRF-TOKEN 쿠키를 받도록 토큰을 만든다
        if (member == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요해요");
        // 탈퇴 등으로 회원이 사라졌으면 로그인하지 않은 것으로
        if (members.find(member.id()).isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요해요");
        return response(member);
    }

    /**
     * 탈퇴 (ADR 0008). 비밀번호를 다시 받아 확인하고, 이 회원의 모든 세션(다른 기기 포함)을 끊는다
     */
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@AuthenticationPrincipal MemberPrincipal member, @Valid @RequestBody Withdrawal body,
            HttpServletRequest request) {
        MemberPrincipal withdrawn = members.withdraw(member.id(), body.password(), request.getRemoteAddr());
        sessions.expireAll(withdrawn);
        sessions.end(request);
    }

    /** XSRF-TOKEN 쿠키만 받는다. 화면이 첫 POST(로그인 · 가입) 전에 부른다 */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void csrf(CsrfToken csrf) {
        csrf.getToken();
    }

    /** 확인 메일의 링크(/verify-email#token=...)로 들어온 화면이 부른다. 로그인하지 않아도 된다 */
    @PostMapping("/email-verification/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmEmail(@Valid @RequestBody VerificationConfirm body) {
        members.confirmEmail(body.token());
    }

    /** 확인 메일을 다시 보낸다. 로그인한 회원만, 같은 이메일로 1시간에 3통까지(넘으면 조용히 보내지 않는다) */
    @PostMapping("/email-verification/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendVerification(@AuthenticationPrincipal MemberPrincipal member) {
        members.resendVerification(member.id());
    }

    /** 가입 여부와 상관없이 항상 202. 가입한 이메일이면 재설정 링크를 보낸다 */
    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestReset(@Valid @RequestBody ResetRequest body) {
        members.requestPasswordReset(body.email());
    }

    /** 비밀번호를 바꾸고 그 회원의 기존 세션을 모두 끊는다. 다시 로그인해야 한다 */
    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmReset(@Valid @RequestBody ResetConfirm body) {
        MemberPrincipal member = members.confirmPasswordReset(body.token(), body.password());
        sessions.expireAll(member);
    }
}
