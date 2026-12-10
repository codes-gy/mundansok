package dev.codesgy.mundansok.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 회원 기능 마이그레이션(V3)이 회원 없이 쌓인 기존 도메인 · 점검을 어떻게 남기는지 확인한다 */
class MemberMigrationTest {

    @Test
    void 기존_도메인과_점검은_남기고_주인_없는_인증과_조회_토큰은_없앤다() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration-" + System.nanoTime() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // 회원 기능 전(V2) 스키마에 예전 데이터를 넣는다
        Flyway.configure().dataSource(dataSource).target("2").load().migrate();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO domain (name, verification_token, verified_at, created_at) VALUES ('legacy.example.com', 'abc', ?, ?)", now, now);
        Long domainId = jdbc.queryForObject("SELECT id FROM domain WHERE name = 'legacy.example.com'", Long.class);
        jdbc.update("INSERT INTO scan (domain_id, status, score, created_at, access_token_hash) VALUES (?, 'DONE', 80, ?, ?)",
                domainId, now, "a".repeat(64));
        jdbc.update("INSERT INTO finding (scan_id, check_id, severity, title, detail, recommendation) VALUES ((SELECT MAX(id) FROM scan), 'tls', 'LOW', 't', 'd', 'r')");

        Flyway.configure().dataSource(dataSource).load().migrate();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain WHERE name = 'legacy.example.com'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT score FROM scan WHERE domain_id = ?", Integer.class, domainId)).isEqualTo(80);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM finding", Integer.class)).isEqualTo(1);
        // 누가 했는지 모르는 예전 인증은 어떤 회원의 인증으로도 옮기지 않는다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain_ownership", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'domain' AND column_name = 'verified_at'",
                Integer.class)).isZero();
        // 회원 기능 전에는 누구나 점검을 요청하고 토큰을 받을 수 있었다. 그 토큰은 더는 열리지 않는다
        assertThat(jdbc.queryForObject("SELECT access_token_hash FROM scan WHERE domain_id = ?", String.class, domainId)).isNull();
        assertThat(jdbc.queryForObject("SELECT requested_by FROM scan WHERE domain_id = ?", Long.class, domainId)).isNull();
    }
}
