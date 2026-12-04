package dev.codesgy.mundansok.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.FakePasswordResetMailer;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** 회원가입 · 로그인 · 로그아웃 · 로그인 시도 제한 · 비밀번호 재설정 (FR-12). 실제 보안 필터 체인을 붙여 돌린다 */
@SpringBootTest
@Import(FakeNetwork.class)
class AuthFlowTest {

    private static final String PASSWORD = "correct-horse-42";

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakePasswordResetMailer mailer;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static String unique(String prefix) {
        return prefix + "-" + System.nanoTime() + "@example.com";
    }

    private static String json(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private ResultActions signup(String email, String password, MockHttpSession session) throws Exception {
        return mvc.perform(post("/api/auth/signup").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json(email, password)));
    }

    private ResultActions login(String email, String password, MockHttpSession session) throws Exception {
        return mvc.perform(post("/api/auth/login").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json(email, password)));
    }

    @Test
    void 가입하면_로그인되고_로그아웃하면_풀린다() throws Exception {
        String email = unique("Signup");
        MockHttpSession session = new MockHttpSession();

        signup(email, PASSWORD, session)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email.toLowerCase()));
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email.toLowerCase()));

        mvc.perform(post("/api/auth/logout").session(session).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void 비밀번호는_BCrypt_해시로만_저장한다() throws Exception {
        String email = unique("hash");
        signup(email, PASSWORD, new MockHttpSession()).andExpect(status().isCreated());

        String hash = jdbc.queryForObject("SELECT password_hash FROM member WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
    }

    @Test
    void 이메일_형식과_비밀번호_정책을_지켜야_가입된다() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signup("not-an-email", PASSWORD, session)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EMAIL"));

        String email = unique("policy");
        // 너무 짧음 · 이메일과 같음 · 흔한 비밀번호 · BCrypt가 읽는 72바이트를 넘음
        for (String weak : new String[] {"short1", email, "1234567890", "가".repeat(25)}) {
            signup(email, weak, session)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("WEAK_PASSWORD"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email)).isZero();
    }

    @Test
    void 같은_이메일로_두_번_가입할_수_없다() throws Exception {
        String email = unique("dup");
        signup(email, PASSWORD, new MockHttpSession()).andExpect(status().isCreated());
        signup(email.toUpperCase(), PASSWORD, new MockHttpSession())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void 로그인하면_세션_id가_바뀐다() throws Exception {
        String email = unique("fixation");
        signup(email, PASSWORD, new MockHttpSession()).andExpect(status().isCreated());

        MockHttpSession session = new MockHttpSession();
        String before = session.getId();
        MvcResult result = login(email, PASSWORD, session)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andReturn();
        assertThat(result.getRequest().getSession().getId()).isNotEqualTo(before);
    }

    @Test
    void 틀린_비밀번호와_없는_이메일은_같은_오류를_준다() throws Exception {
        String email = unique("wrong");
        signup(email, PASSWORD, new MockHttpSession()).andExpect(status().isCreated());

        String wrongPassword = login(email, "not-the-password", new MockHttpSession())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = login(unique("nobody"), "not-the-password", new MockHttpSession())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        assertThat(unknownEmail.replaceAll("\"instance\":\"[^\"]*\"", ""))
                .isEqualTo(wrongPassword.replaceAll("\"instance\":\"[^\"]*\"", ""));
    }

    @Test
    void 다섯_번_틀리면_맞는_비밀번호도_잠시_막는다() throws Exception {
        String email = unique("brute");
        signup(email, PASSWORD, new MockHttpSession()).andExpect(status().isCreated());

        for (int i = 0; i < 5; i++) {
            login(email, "guess-" + i + "-wrong", new MockHttpSession()).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD, new MockHttpSession())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("LOGIN_TOO_MANY_ATTEMPTS"));
    }

    @Test
    void CSRF_토큰_없이는_로그인_요청을_받지_않는다() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(json(unique("csrf"), PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    @Test
    void 로그인하지_않으면_도메인_API를_쓸_수_없다() throws Exception {
        mvc.perform(post("/api/domains").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"example.com\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/domains"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/domains/{id}/scans", 1).with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void 비밀번호를_재설정하면_예전_비밀번호와_기존_세션이_막힌다() throws Exception {
        String email = unique("reset");
        MockHttpSession oldSession = new MockHttpSession();
        signup(email, PASSWORD, oldSession).andExpect(status().isCreated());

        mvc.perform(post("/api/auth/password-reset/request").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        String token = mailer.lastTokenFor(email);
        String stored = jdbc.queryForObject("SELECT token_hash FROM password_reset_token WHERE member_id = (SELECT id FROM member WHERE email = ?)",
                String.class, email);
        assertThat(stored).hasSize(64).isNotEqualTo(token);

        String newPassword = "brand-new-secret-77";
        mvc.perform(post("/api/auth/password-reset/confirm").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"password\":\"" + newPassword + "\"}"))
                .andExpect(status().isNoContent());

        login(email, PASSWORD, new MockHttpSession()).andExpect(status().isUnauthorized());
        login(email, newPassword, new MockHttpSession()).andExpect(status().isOk());
        // 재설정 전에 로그인해 둔 세션(빼앗긴 세션일 수 있다)은 끊긴다
        mvc.perform(get("/api/auth/me").session(oldSession)).andExpect(status().isUnauthorized());

        // 한 번 쓴 토큰은 다시 못 쓴다
        mvc.perform(post("/api/auth/password-reset/confirm").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"password\":\"another-secret-88\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
    }

    @Test
    void 없는_이메일로_재설정을_요청해도_같은_응답이고_메일은_가지_않는다() throws Exception {
        String email = unique("ghost");
        mvc.perform(post("/api/auth/password-reset/request").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        assertThat(mailer.sentTo(email)).isEmpty();
    }

    @Test
    void 만료된_재설정_토큰은_쓸_수_없다() throws Exception {
        String email = unique("expired");
        signup(email, PASSWORD, new MockHttpSession()).andExpect(status().isCreated());
        mvc.perform(post("/api/auth/password-reset/request").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        String token = mailer.lastTokenFor(email);
        jdbc.update("UPDATE password_reset_token SET expires_at = ? WHERE member_id = (SELECT id FROM member WHERE email = ?)",
                Timestamp.from(Instant.now().minusSeconds(1)), email);

        mvc.perform(post("/api/auth/password-reset/confirm").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"password\":\"brand-new-secret-77\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
        login(email, PASSWORD, new MockHttpSession()).andExpect(status().isOk());
    }
}
