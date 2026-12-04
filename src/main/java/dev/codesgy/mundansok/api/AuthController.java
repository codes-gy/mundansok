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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 회원가입 · 로그인 · 비밀번호 재설정 (FR-12). 로그아웃은 Spring Security가 POST /api/auth/logout으로 처리한다 */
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

    public record MemberResponse(Long id, String email) {

        static MemberResponse of(MemberPrincipal member) {
            return new MemberResponse(member.id(), member.email());
        }
    }

    /** 가입하면 바로 로그인한 상태가 된다 */
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public MemberResponse signup(@Valid @RequestBody Credentials body, HttpServletRequest request,
            HttpServletResponse response) {
        Member member = members.signup(body.email(), body.password());
        sessions.start(member.toPrincipal(), request, response);
        return MemberResponse.of(member.toPrincipal());
    }

    @PostMapping("/login")
    public MemberResponse login(@Valid @RequestBody Credentials body, HttpServletRequest request,
            HttpServletResponse response) {
        MemberPrincipal member = members.authenticate(body.email(), body.password(), request.getRemoteAddr());
        sessions.start(member, request, response);
        return MemberResponse.of(member);
    }

    /** 로그인한 회원. 로그인하지 않았으면 401 */
    @GetMapping("/me")
    public MemberResponse me(@AuthenticationPrincipal MemberPrincipal member, CsrfToken csrf) {
        csrf.getToken(); // 화면이 다음 POST에 쓸 XSRF-TOKEN 쿠키를 받도록 토큰을 만든다
        if (member == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요해요");
        // 탈퇴 등으로 회원이 사라졌으면 로그인하지 않은 것으로
        if (members.find(member.id()).isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요해요");
        return MemberResponse.of(member);
    }

    /** XSRF-TOKEN 쿠키만 받는다. 화면이 첫 POST(로그인 · 가입) 전에 부른다 */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void csrf(CsrfToken csrf) {
        csrf.getToken();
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
