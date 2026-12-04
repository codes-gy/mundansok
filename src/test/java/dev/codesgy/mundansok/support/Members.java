package dev.codesgy.mundansok.support;

import dev.codesgy.mundansok.member.MemberPrincipal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 테스트용 회원 행을 넣고, 그 회원으로 로그인한 것처럼 요청을 보낸다 */
public final class Members {

    private Members() {}

    /** 비밀번호로는 로그인할 수 없는 회원(해시 대신 쓰지 않는 값). 세션은 as()로 흉내 낸다 */
    public static Long create(JdbcTemplate jdbc, String email) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO member (email, password_hash, created_at, password_changed_at) VALUES (?, '{noop}unused-password', ?, ?)",
                email, now, now);
        return jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
    }

    /** 이 회원으로 로그인한 상태 + CSRF 토큰 */
    public static RequestPostProcessor as(Long memberId) {
        var auth = new UsernamePasswordAuthenticationToken(new MemberPrincipal(memberId, "member" + memberId + "@test.example"),
                null, List.of());
        RequestPostProcessor login = SecurityMockMvcRequestPostProcessors.authentication(auth);
        RequestPostProcessor csrf = SecurityMockMvcRequestPostProcessors.csrf();
        return request -> csrf.postProcessRequest(login.postProcessRequest(request));
    }
}
