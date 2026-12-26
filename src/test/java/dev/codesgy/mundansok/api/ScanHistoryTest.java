package dev.codesgy.mundansok.api;

import static dev.codesgy.mundansok.support.Members.as;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.codesgy.mundansok.support.FakeDnsResolver;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.Members;
import dev.codesgy.mundansok.support.TestRows;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** 도메인별 점검 이력(FR-13): 소유 인증한 회원만, 최근 것부터 */
@SpringBootTest
@Import(FakeNetwork.class)
class ScanHistoryTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakeDnsResolver dns;

    MockMvc mvc;
    String name;
    Long owner;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        name = "history-" + System.nanoTime() + ".example.com";
        owner = Members.create(jdbc, name.replace(".example.com", "@example.com"));
    }

    @AfterEach
    void clearDns() {
        dns.clear();
    }

    private ResultActions history(Long domainId, Long memberId) throws Exception {
        return mvc.perform(get("/api/domains/{id}/scans", domainId).with(as(memberId)));
    }

    private Long done(Long domainId, int score, Duration ago) {
        Long id = TestRows.scan(jdbc, domainId, "DONE", Instant.now().minus(ago));
        jdbc.update("UPDATE scan SET score = ? WHERE id = ?", score, id);
        return id;
    }

    @Test
    void 최근_점검부터_상태와_점수를_준다() throws Exception {
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner);
        Long first = done(domainId, 40, Duration.ofDays(14));
        Long failed = TestRows.scan(jdbc, domainId, "FAILED", Instant.now().minus(Duration.ofDays(7)));
        Long last = done(domainId, 87, Duration.ofHours(1));
        done(TestRows.verifiedDomain(jdbc, "other-" + name, owner), 10, Duration.ofDays(1));

        history(domainId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.domainId").value(domainId))
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.scans[*].id", contains(last.intValue(), failed.intValue(), first.intValue())))
                .andExpect(jsonPath("$.scans[*].score", contains(87, null, 40)))
                .andExpect(jsonPath("$.scans[1].status").value("FAILED"))
                .andExpect(jsonPath("$.scans[0].requestedBy").doesNotExist());
    }

    @Test
    void 점검한_적이_없으면_빈_목록이다() throws Exception {
        history(TestRows.verifiedDomain(jdbc, name, owner), owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.scans", hasSize(0)));
    }

    @Test
    void 최근_100건까지만_준다() throws Exception {
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner);
        for (int i = 0; i < 101; i++) done(domainId, i % 100, Duration.ofDays(i));

        history(domainId, owner).andExpect(jsonPath("$.scans", hasSize(100)))
                .andExpect(jsonPath("$.scans[0].score").value(0))
                .andExpect(jsonPath("$.scans[99].score").value(99));
    }

    @Test
    void 등록하지_않은_회원에게는_없는_도메인과_같고_인증_전이면_거절한다() throws Exception {
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner);
        done(domainId, 40, Duration.ofDays(1));
        Long stranger = Members.create(jdbc, "stranger-" + System.nanoTime() + "@example.com");
        history(domainId, stranger).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DOMAIN_NOT_FOUND"));

        TestRows.verifiedDomain(jdbc, name, stranger, null);
        history(domainId, stranger).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DOMAIN_NOT_VERIFIED"));

        mvc.perform(get("/api/domains/{id}/scans", domainId)).andExpect(status().isUnauthorized());
    }

    @Test
    void 인증이_만료되면_TXT를_다시_확인한다() throws Exception {
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner, Instant.now().minus(Duration.ofDays(2)));
        history(domainId, owner).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOMAIN_VERIFICATION_EXPIRED"));

        dns.txt("_mundansok-verify." + name, "mundansok-verify=token");
        history(domainId, owner).andExpect(status().isOk());
    }
}
