package dev.codesgy.mundansok.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.codesgy.mundansok.support.FakeDnsResolver;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.Members;
import dev.codesgy.mundansok.support.TestRows;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** 도메인 소유 인증은 회원마다 따로 하고, 인증한 회원만 점검을 요청하고 결과를 본다 (FR-12) */
@SpringBootTest
@Import(FakeNetwork.class)
class DomainOwnershipTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakeDnsResolver dns;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        dns.clear();
    }

    private static String unique(String prefix) {
        return prefix + "-" + System.nanoTime();
    }

    private String register(Long memberId, String name) throws Exception {
        return mvc.perform(post("/api/domains").with(Members.as(memberId))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void 같은_도메인이라도_회원마다_인증_값이_다르다() throws Exception {
        Long alice = Members.create(jdbc, unique("alice") + "@example.com");
        Long bob = Members.create(jdbc, unique("bob") + "@example.com");
        String name = unique("shared") + ".example.com";

        String forAlice = register(alice, name);
        String forBob = register(bob, name);

        assertThat((Object) JsonPath.read(forBob, "$.id")).isEqualTo(JsonPath.read(forAlice, "$.id"));
        assertThat((String) JsonPath.read(forBob, "$.verification.value"))
                .isNotEqualTo(JsonPath.read(forAlice, "$.verification.value"));
        // 같은 회원이 다시 등록하면 같은 값
        assertThat((String) JsonPath.read(register(alice, name), "$.verification.value"))
                .isEqualTo(JsonPath.read(forAlice, "$.verification.value"));
    }

    @Test
    void 다른_회원이_넣은_TXT로는_인증되지_않는다() throws Exception {
        Long owner = Members.create(jdbc, unique("owner") + "@example.com");
        Long other = Members.create(jdbc, unique("other") + "@example.com");
        String name = unique("claim") + ".example.com";

        String forOwner = register(owner, name);
        Integer id = JsonPath.read(forOwner, "$.id");
        // TXT 레코드는 누구나 조회할 수 있다. 주인의 값이 DNS에 있어도 다른 회원은 자기 값을 넣어야 한다
        dns.txt("_mundansok-verify." + name, JsonPath.<String>read(forOwner, "$.verification.value"));
        register(other, name);

        mvc.perform(post("/api/domains/{id}/verify", id).with(Members.as(other)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERIFICATION_RECORD_NOT_FOUND"));
        mvc.perform(post("/api/domains/{id}/scans", id).with(Members.as(other)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOMAIN_NOT_VERIFIED"));

        mvc.perform(post("/api/domains/{id}/verify", id).with(Members.as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true));
    }

    @Test
    void 등록하지_않은_회원에게는_없는_도메인처럼_보인다() throws Exception {
        Long owner = Members.create(jdbc, unique("owner") + "@example.com");
        Long stranger = Members.create(jdbc, unique("stranger") + "@example.com");
        Long domainId = TestRows.verifiedDomain(jdbc, unique("mine") + ".example.com", owner);

        mvc.perform(post("/api/domains/{id}/verify", domainId).with(Members.as(stranger)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOMAIN_NOT_FOUND"));
        mvc.perform(post("/api/domains/{id}/scans", domainId).with(Members.as(stranger)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOMAIN_NOT_FOUND"));
    }

    @Test
    void 점검_결과는_인증한_회원과_공유_링크만_볼_수_있다() throws Exception {
        Long owner = Members.create(jdbc, unique("owner") + "@example.com");
        Long coOwner = Members.create(jdbc, unique("coowner") + "@example.com");
        Long pending = Members.create(jdbc, unique("pending") + "@example.com");
        Long stranger = Members.create(jdbc, unique("stranger") + "@example.com");
        String name = unique("result") + ".example.com";
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner);
        TestRows.verifiedDomain(jdbc, name, coOwner);
        TestRows.verifiedDomain(jdbc, name, pending, null);

        String requested = mvc.perform(post("/api/domains/{id}/scans", domainId).with(Members.as(owner)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Integer scanId = JsonPath.read(requested, "$.id");
        String token = JsonPath.read(requested, "$.accessToken");
        assertThat(jdbc.queryForObject("SELECT requested_by FROM scan WHERE id = ?", Long.class, scanId)).isEqualTo(owner);

        // 로그인한 주인은 토큰 없이 볼 수 있다. 같은 도메인을 따로 인증한 회원도 볼 수 있다
        mvc.perform(get("/api/scans/{id}", scanId).with(Members.as(owner))).andExpect(status().isOk());
        mvc.perform(get("/api/scans/{id}", scanId).with(Members.as(coOwner))).andExpect(status().isOk());
        // 등록만 하고 인증하지 않은 회원 · 상관없는 회원 · 로그인하지 않은 사람은 없는 점검과 같은 404
        for (Long memberId : List.of(pending, stranger)) {
            mvc.perform(get("/api/scans/{id}", scanId).with(Members.as(memberId)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("SCAN_NOT_FOUND"));
        }
        mvc.perform(get("/api/scans/{id}", scanId)).andExpect(status().isNotFound());
        // 주인이 건넨 공유 링크(조회 토큰)는 로그인 없이도 열린다
        mvc.perform(get("/api/scans/{id}", scanId).header("X-Scan-Token", token)).andExpect(status().isOk());
    }

    @Test
    void 인증이_만료된_회원은_TXT가_없으면_결과를_볼_수_없다() throws Exception {
        Long owner = Members.create(jdbc, unique("owner") + "@example.com");
        String name = unique("expiredview") + ".example.com";
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner, Instant.now().minus(Duration.ofHours(25)));
        Long scanId = TestRows.scan(jdbc, domainId, "DONE", Instant.now().minus(Duration.ofHours(2)));

        mvc.perform(get("/api/scans/{id}", scanId).with(Members.as(owner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOMAIN_VERIFICATION_EXPIRED"));

        dns.txt("_mundansok-verify." + name, "mundansok-verify=token");
        mvc.perform(get("/api/scans/{id}", scanId).with(Members.as(owner))).andExpect(status().isOk());
    }

    @Test
    void 내_도메인_목록에는_내가_등록한_도메인과_최근_점검만_나온다() throws Exception {
        Long me = Members.create(jdbc, unique("me") + "@example.com");
        Long other = Members.create(jdbc, unique("other") + "@example.com");
        String mine = unique("listed") + ".example.com";
        Long mineId = TestRows.verifiedDomain(jdbc, mine, me);
        Long scanId = TestRows.scan(jdbc, mineId, "DONE", Instant.now());
        register(me, unique("todo") + ".example.com");
        TestRows.verifiedDomain(jdbc, unique("notmine") + ".example.com", other);

        String body = mvc.perform(get("/api/domains").with(Members.as(me)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(body, "$[*].name");
        assertThat(names).hasSize(2).contains(mine);
        List<Integer> lastScanIds = JsonPath.read(body, "$[?(@.name == '" + mine + "')].lastScan.id");
        assertThat(lastScanIds).containsExactly(scanId.intValue());
        List<Boolean> verified = JsonPath.read(body, "$[?(@.name == '" + mine + "')].verified");
        assertThat(verified).containsExactly(true);
    }

    @Test
    void 인증하지_않은_회원의_목록에는_주인이_돌린_점검이_보이지_않는다() throws Exception {
        Long owner = Members.create(jdbc, unique("owner") + "@example.com");
        Long pending = Members.create(jdbc, unique("pending") + "@example.com");
        String name = unique("listleak") + ".example.com";
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner);
        Long scanId = TestRows.scan(jdbc, domainId, "DONE", Instant.now());
        register(pending, name);

        mvc.perform(get("/api/domains").with(Members.as(pending)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value(name))
                .andExpect(jsonPath("$[0].verified").value(false))
                .andExpect(jsonPath("$[0].lastScan").value(nullValue()));
        // 인증한 주인에게는 그대로 보인다
        mvc.perform(get("/api/domains").with(Members.as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].lastScan.id").value(scanId));
    }

    @Test
    void 인증이_만료된_회원의_목록에는_최근_점검이_없고_다시_인증하면_보인다() throws Exception {
        Long owner = Members.create(jdbc, unique("owner") + "@example.com");
        String name = unique("listexpired") + ".example.com";
        Long domainId = TestRows.verifiedDomain(jdbc, name, owner, Instant.now().minus(Duration.ofHours(25)));
        Long scanId = TestRows.scan(jdbc, domainId, "DONE", Instant.now().minus(Duration.ofHours(26)));

        // 화면이 "인증 전"과 "인증 만료"를 구분하도록 마지막 인증 시각과 TXT 안내는 준다
        mvc.perform(get("/api/domains").with(Members.as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].verified").value(false))
                .andExpect(jsonPath("$[0].verifiedAt").isNotEmpty())
                .andExpect(jsonPath("$[0].verification.value").isNotEmpty())
                .andExpect(jsonPath("$[0].lastScan").value(nullValue()));

        dns.txt("_mundansok-verify." + name, "mundansok-verify=token");
        mvc.perform(post("/api/domains/{id}/verify", domainId).with(Members.as(owner))).andExpect(status().isOk());
        mvc.perform(get("/api/domains").with(Members.as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].verified").value(true))
                .andExpect(jsonPath("$[0].lastScan.id").value(scanId));
    }
}
