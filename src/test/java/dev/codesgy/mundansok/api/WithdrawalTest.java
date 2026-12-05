package dev.codesgy.mundansok.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.codesgy.mundansok.support.FakeAccountMailer;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.TestRows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** 회원 탈퇴: 비밀번호를 다시 확인하고, 데이터 처리 방침(ADR 0008)대로 지우거나 익명으로 만든다 */
@SpringBootTest
@Import(FakeNetwork.class)
class WithdrawalTest {

    private static final String PASSWORD = "correct-horse-42";

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakeAccountMailer mailer;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static String unique(String prefix) {
        return prefix + "-" + System.nanoTime() + "@example.com";
    }

    private ResultActions post(String path, String body, MockHttpSession session) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .session(session).with(csrf()).with(request -> {
                    request.setRemoteAddr("198.19.1." + (System.nanoTime() % 200 + 1));
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 가입 · 이메일 확인 · 로그인까지 마친 세션 */
    private MockHttpSession member(String email) throws Exception {
        post("/api/auth/signup", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", new MockHttpSession())
                .andExpect(status().isAccepted());
        post("/api/auth/email-verification/confirm", "{\"token\":\"" + mailer.lastVerificationTokenFor(email) + "\"}",
                new MockHttpSession()).andExpect(status().isNoContent());
        MockHttpSession session = new MockHttpSession();
        post("/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", session)
                .andExpect(status().isOk());
        return session;
    }

    private ResultActions withdraw(MockHttpSession session, String password) throws Exception {
        return mvc.perform(delete("/api/auth/me").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"" + password + "\"}"));
    }

    @Test
    void 비밀번호가_틀리면_탈퇴하지_않는다() throws Exception {
        String email = unique("keep");
        MockHttpSession session = member(email);

        withdraw(session, "not-my-password")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email)).isOne();
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
    }

    @Test
    void 탈퇴하면_회원_정보와_소유_인증을_지우고_점검_기록은_요청자를_지워_남긴다() throws Exception {
        String email = unique("leave");
        MockHttpSession session = member(email);
        Long memberId = jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
        String domain = "leave-" + System.nanoTime() + ".example.com";
        Long domainId = TestRows.verifiedDomain(jdbc, domain, memberId);

        String requested = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/domains/{id}/scans", domainId).session(session).with(csrf()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Integer scanId = JsonPath.read(requested, "$.id");
        String shareToken = JsonPath.read(requested, "$.accessToken");
        // 다른 세션도 하나 열어 둔다
        MockHttpSession otherDevice = new MockHttpSession();
        post("/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", otherDevice)
                .andExpect(status().isOk());
        post("/api/auth/password-reset/request", "{\"email\":\"" + email + "\"}", new MockHttpSession())
                .andExpect(status().isAccepted());

        withdraw(session, PASSWORD).andExpect(status().isNoContent());

        // 회원 · 소유 인증 · 토큰은 지운다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE id = ?", Integer.class, memberId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain_ownership WHERE member_id = ?", Integer.class, memberId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_token WHERE member_id = ?", Integer.class, memberId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verification_token WHERE member_id = ?", Integer.class, memberId)).isZero();
        // 점검 기록은 도메인의 기록이라 남기되 누가 요청했는지는 지우고, 이 회원이 만든 공유 링크는 끊는다
        assertThat(jdbc.queryForObject("SELECT requested_by FROM scan WHERE id = ?", Long.class, scanId)).isNull();
        mvc.perform(get("/api/scans/{id}", scanId).header("X-Scan-Token", shareToken)).andExpect(status().isNotFound());
        // 도메인 행은 다른 회원도 쓸 수 있어 남는다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain WHERE id = ?", Integer.class, domainId)).isOne();

        // 이 세션과 다른 기기의 세션 모두 끊긴다
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").session(otherDevice)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/domains").session(otherDevice)).andExpect(status().isUnauthorized());

        // 같은 이메일로 다시 가입할 수 있다
        post("/api/auth/signup", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", new MockHttpSession())
                .andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email)).isOne();
    }

    @Test
    void 로그인하지_않으면_탈퇴할_수_없다() throws Exception {
        mvc.perform(delete("/api/auth/me").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }
}
