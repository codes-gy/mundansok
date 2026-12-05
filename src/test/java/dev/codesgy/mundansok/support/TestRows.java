package dev.codesgy.mundansok.support;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;

/** 테스트용으로 도메인 · 점검 행을 바로 넣는다 (상태 · 시각을 마음대로 정하려고) */
public final class TestRows {

    private TestRows() {}

    /** 주인(회원)이 없는 도메인 행. 점검 실행 · 정리처럼 회원과 상관없는 테스트에 쓴다 */
    public static Long domain(JdbcTemplate jdbc, String name) {
        jdbc.update("INSERT INTO domain (name, created_at) VALUES (?, ?)", name, Timestamp.from(Instant.now()));
        return jdbc.queryForObject("SELECT id FROM domain WHERE name = ?", Long.class, name);
    }

    public static Long verifiedDomain(JdbcTemplate jdbc, String name, Long memberId) {
        return verifiedDomain(jdbc, name, memberId, Instant.now());
    }

    /**
     * 회원이 소유 인증을 마친 도메인. 인증 시각을 정해 넣는다.
     * 인증 토큰은 'token'이라 TXT 값은 mundansok-verify=token. 이미 있는 도메인 이름이면 그 도메인에 회원을 붙인다
     */
    public static Long verifiedDomain(JdbcTemplate jdbc, String name, Long memberId, Instant verifiedAt) {
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM domain WHERE name = ?", Integer.class, name);
        Long domainId = exists == 0 ? domain(jdbc, name)
                : jdbc.queryForObject("SELECT id FROM domain WHERE name = ?", Long.class, name);
        jdbc.update("INSERT INTO domain_ownership (domain_id, member_id, verification_token, verified_at, created_at) VALUES (?, ?, 'token', ?, ?)",
                domainId, memberId, verifiedAt == null ? null : Timestamp.from(verifiedAt), Timestamp.from(Instant.now()));
        return domainId;
    }

    public static Long scan(JdbcTemplate jdbc, Long domainId, String status, Instant createdAt) {
        jdbc.update("INSERT INTO scan (domain_id, status, created_at) VALUES (?, ?, ?)",
                domainId, status, Timestamp.from(createdAt));
        return jdbc.queryForObject("SELECT MAX(id) FROM scan WHERE domain_id = ?", Long.class, domainId);
    }
}
