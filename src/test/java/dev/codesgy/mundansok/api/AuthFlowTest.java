package dev.codesgy.mundansok.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.codesgy.mundansok.support.FakeAccountMailer;
import dev.codesgy.mundansok.support.FakeAccountMailer.Kind;
import dev.codesgy.mundansok.support.FakeNetwork;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 회원가입 · 이메일 확인 · 로그인 · 로그아웃 · 로그인 지연 · 비밀번호 재설정 (FR-12, ADR 0005 · 0007 · 0009).
 * 실제 보안 필터 체인을 붙여 돌린다. 테스트끼리 IP 제한이 섞이지 않게 요청마다 접속 IP를 정해 보낸다
 */
@SpringBootTest
@Import(FakeNetwork.class)
class AuthFlowTest {

    private static final String PASSWORD = "correct-horse-42";
    private static final AtomicInteger IPS = new AtomicInteger(1);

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
        return (prefix + "-" + System.nanoTime() + "@example.com").toLowerCase();
    }

    /** 테스트마다 다른 문서용 IP(198.18.0.0/15) */
    private static String newIp() {
        int n = IPS.getAndIncrement();
        return "198.18." + (n / 250) + "." + (n % 250 + 1);
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private static String json(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private ResultActions signup(String email, String password, MockHttpSession session, String ip) throws Exception {
        return mvc.perform(post("/api/auth/signup").session(session).with(csrf()).with(from(ip))
                .contentType(MediaType.APPLICATION_JSON).content(json(email, password)));
    }

    private ResultActions signup(String email, String password) throws Exception {
        return signup(email, password, new MockHttpSession(), newIp());
    }

    private ResultActions login(String email, String password, MockHttpSession session, String ip) throws Exception {
        return mvc.perform(post("/api/auth/login").session(session).with(csrf()).with(from(ip))
                .contentType(MediaType.APPLICATION_JSON).content(json(email, password)));
    }

    private ResultActions login(String email, String password, MockHttpSession session) throws Exception {
        return login(email, password, session, newIp());
    }

    private ResultActions confirmEmail(String token) throws Exception {
        return mvc.perform(post("/api/auth/email-verification/confirm").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + token + "\"}"));
    }

    /** 가입 → 메일 링크로 확인까지 마친 회원 */
    private void signupVerified(String email) throws Exception {
        signup(email, PASSWORD).andExpect(status().isAccepted());
        confirmEmail(mailer.lastVerificationTokenFor(email)).andExpect(status().isNoContent());
    }

    @Test
    void 가입하면_확인_메일만_가고_로그인되지_않는다() throws Exception {
        String email = unique("Signup");
        MockHttpSession session = new MockHttpSession();

        signup(email, PASSWORD, session, newIp())
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VERIFICATION_SENT"));
        assertThat(mailer.sentTo(email, Kind.EMAIL_VERIFICATION)).hasSize(1);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void 이미_가입한_이메일로_가입해도_같은_응답이고_안내_메일만_간다() throws Exception {
        String email = unique("dup");
        String first = signup(email, PASSWORD).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String again = signup(email.toUpperCase(), "another-secret-99").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        // 응답만으로는 이미 가입했는지 알 수 없다 (ADR 0007)
        assertThat(again).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email)).isOne();
        // 주인에게는 "이미 가입돼 있어요" 메일이 가고, 새 확인 링크는 가지 않는다
        assertThat(mailer.sentTo(email, Kind.ALREADY_REGISTERED)).hasSize(1);
        assertThat(mailer.sentTo(email, Kind.EMAIL_VERIFICATION)).hasSize(1);
    }

    @Test
    void 이메일을_확인하기_전에는_로그인은_되지만_도메인_기능은_막힌다() throws Exception {
        String email = unique("unverified");
        signup(email, PASSWORD).andExpect(status().isAccepted());
        MockHttpSession session = new MockHttpSession();
        login(email, PASSWORD, session)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(false));

        mvc.perform(post("/api/domains").session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"example.com\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        mvc.perform(get("/api/domains").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));

        // 확인 링크를 누르면 같은 세션에서 바로 쓸 수 있다
        confirmEmail(mailer.lastVerificationTokenFor(email)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.emailVerified").value(true));
        mvc.perform(get("/api/domains").session(session)).andExpect(status().isOk());
    }

    @Test
    void 확인_링크는_한_번만_쓸_수_있고_만료되면_다시_보내야_한다() throws Exception {
        String email = unique("verify-once");
        signup(email, PASSWORD).andExpect(status().isAccepted());
        String token = mailer.lastVerificationTokenFor(email);
        jdbc.update("UPDATE email_verification_token SET expires_at = ? WHERE member_id = (SELECT id FROM member WHERE email = ?)",
                Timestamp.from(Instant.now().minusSeconds(1)), email);
        confirmEmail(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_TOKEN"));

        MockHttpSession session = new MockHttpSession();
        login(email, PASSWORD, session).andExpect(status().isOk());
        mvc.perform(post("/api/auth/email-verification/resend").session(session).with(csrf()))
                .andExpect(status().isAccepted());
        String fresh = mailer.lastVerificationTokenFor(email);
        assertThat(fresh).isNotEqualTo(token);
        confirmEmail(fresh).andExpect(status().isNoContent());
        confirmEmail(fresh).andExpect(status().isBadRequest());
    }

    @Test
    void 비밀번호는_BCrypt_해시로만_저장한다() throws Exception {
        String email = unique("hash");
        signup(email, PASSWORD).andExpect(status().isAccepted());

        String hash = jdbc.queryForObject("SELECT password_hash FROM member WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
    }

    @Test
    void 이메일_형식과_비밀번호_정책을_지켜야_가입된다() throws Exception {
        signup("not-an-email", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EMAIL"));

        String email = unique("policy");
        // 너무 짧음 · 이메일과 같음 · 흔한 비밀번호 · BCrypt가 읽는 72바이트를 넘음
        for (String weak : new String[] {"short1", email, "1234567890", "가".repeat(25)}) {
            signup(email, weak)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("WEAK_PASSWORD"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email)).isZero();
    }

    @Test
    void 로그인하면_세션_id가_바뀌고_로그아웃하면_풀린다() throws Exception {
        String email = unique("fixation");
        signupVerified(email);

        MockHttpSession session = new MockHttpSession();
        String before = session.getId();
        MvcResult result = login(email, PASSWORD, session)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andReturn();
        assertThat(result.getRequest().getSession().getId()).isNotEqualTo(before);

        mvc.perform(post("/api/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void 틀린_비밀번호와_없는_이메일은_같은_오류를_준다() throws Exception {
        String email = unique("wrong");
        signupVerified(email);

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
    void 같은_곳에서_다섯_번_틀리면_잠시_기다려야_하고_Retry_After를_준다() throws Exception {
        String email = unique("brute");
        signupVerified(email);
        String attacker = newIp();

        for (int i = 0; i < 5; i++) {
            login(email, "guess-" + i + "-wrong", new MockHttpSession(), attacker).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD, new MockHttpSession(), attacker)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("LOGIN_TOO_MANY_ATTEMPTS"))
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void 다른_곳에서_남의_계정을_찔러도_주인은_로그인할_수_있다() throws Exception {
        String email = unique("victim");
        signupVerified(email);
        String attacker = newIp();

        for (int i = 0; i < 6; i++) {
            login(email, "guess-" + i + "-wrong", new MockHttpSession(), attacker);
        }
        // 고정 15분 잠금이었을 때는 주인도 막혔다. 이제 지연은 (이메일, IP) 쌍마다 걸린다 (ADR 0009)
        login(email, PASSWORD, new MockHttpSession(), newIp()).andExpect(status().isOk());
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
        signupVerified(email);
        MockHttpSession oldSession = new MockHttpSession();
        login(email, PASSWORD, oldSession).andExpect(status().isOk());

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
    void 재설정_메일의_링크로_비밀번호를_바꾸면_이메일도_확인된_것으로_본다() throws Exception {
        String email = unique("reset-verifies");
        signup(email, PASSWORD).andExpect(status().isAccepted());
        mvc.perform(post("/api/auth/password-reset/request").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/auth/password-reset/confirm").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + mailer.lastTokenFor(email) + "\",\"password\":\"brand-new-secret-77\"}"))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT email_verified_at FROM member WHERE email = ?", Timestamp.class, email)).isNotNull();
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
        signupVerified(email);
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

    @Test
    void 같은_IP에서_가입을_많이_하면_막는다() throws Exception {
        String ip = newIp();
        // 기본 한도: IP당 1시간 10번 (application.yaml mundansok.auth.signup)
        for (int i = 0; i < 10; i++) {
            signup(unique("many" + i), PASSWORD, new MockHttpSession(), ip).andExpect(status().isAccepted());
        }
        signup(unique("many-over"), PASSWORD, new MockHttpSession(), ip)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("SIGNUP_TOO_MANY_REQUESTS"));
    }
}
