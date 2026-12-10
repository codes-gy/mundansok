package dev.codesgy.mundansok.member;

import java.io.Serializable;
import java.security.Principal;
import org.springframework.security.core.AuthenticatedPrincipal;

/**
 * 로그인한 회원. 세션에 들어가므로 바뀌지 않는 값(id · 이메일)만 담는다.
 * getName()은 회원별 세션 목록의 키다 — Spring Session(Redis)이 이 이름으로 세션을 색인해 비밀번호 재설정 · 탈퇴 때
 * 다른 서버의 세션까지 찾아 끊는다 (ADR 0009). 이메일 대신 바뀌지 않는 id를 쓴다
 */
public record MemberPrincipal(Long id, String email) implements Serializable, Principal, AuthenticatedPrincipal {

    @Override
    public String getName() {
        return "member:" + id;
    }
}
