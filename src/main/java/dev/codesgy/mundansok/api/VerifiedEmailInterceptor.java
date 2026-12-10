package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.member.Member;
import dev.codesgy.mundansok.member.MemberPrincipal;
import dev.codesgy.mundansok.member.MemberService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 도메인 API(/api/domains/**)는 이메일 확인을 마친 회원만 쓴다 (ADR 0007).
 * 세션에는 로그인 때의 값만 있어서, 확인 여부는 요청마다 DB에서 본다 — 다른 탭에서 확인 링크를 누르면 바로 반영된다.
 * 회원 행이 없으면(탈퇴) 로그인하지 않은 것으로 본다
 */
@Component
public class VerifiedEmailInterceptor implements HandlerInterceptor {

    private final MemberService members;

    public VerifiedEmailInterceptor(MemberService members) {
        this.members = members;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof MemberPrincipal principal)) {
            return true; // 로그인 여부는 보안 필터가 이미 봤다
        }
        Optional<Member> member = members.find(principal.id());
        if (member.isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요해요");
        if (!member.get().isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED", "가입 확인 메일의 링크를 눌러 이메일 확인을 마쳐 주세요");
        }
        return true;
    }
}
