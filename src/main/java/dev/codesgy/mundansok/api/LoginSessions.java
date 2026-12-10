package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.member.MemberPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;

/** 로그인 세션을 만들고 끊는다. 폼 로그인 필터 대신 JSON API로 로그인하므로 필터가 하던 일을 여기서 한다 */
@Component
public class LoginSessions {

    private final SecurityContextRepository contextRepository;
    private final SessionRegistry sessionRegistry;
    private final CsrfAuthenticationStrategy csrfStrategy;

    public LoginSessions(SecurityContextRepository contextRepository, SessionRegistry sessionRegistry,
            CsrfTokenRepository csrfTokenRepository) {
        this.contextRepository = contextRepository;
        this.sessionRegistry = sessionRegistry;
        this.csrfStrategy = new CsrfAuthenticationStrategy(csrfTokenRepository);
    }

    /**
     * 1. 세션 id를 바꾼다 — 로그인 전에 심어 둔 세션 id를 그대로 쓰게 하는 세션 고정 공격 방지
     * 2. 로그인 정보를 세션에 저장하고, 비밀번호 재설정 때 끊을 수 있게 회원별 세션 목록에 넣는다
     * 3. CSRF 토큰을 새로 발급한다
     */
    public void start(MemberPrincipal member, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        String sessionId = request.getSession(true).getId();

        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(member, null,
                List.of(new SimpleGrantedAuthority("ROLE_MEMBER")));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        sessionRegistry.registerNewSession(sessionId, member);
        csrfStrategy.onAuthentication(authentication, request, response);
    }

    /**
     * 이 회원의 세션을 모두 만료시킨다. 다음 요청부터 401.
     * 기본(메모리)은 이 서버의 세션만, redis 프로필에서는 Spring Session 색인으로 모든 서버의 세션을 찾는다 (SessionConfig)
     */
    public void expireAll(MemberPrincipal member) {
        for (SessionInformation session : sessionRegistry.getAllSessions(member, false)) {
            session.expireNow();
        }
    }

    /** 지금 요청의 세션을 끝낸다 (탈퇴한 뒤) */
    public void end(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }
}
