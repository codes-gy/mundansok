package dev.codesgy.mundansok.cluster;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codesgy.mundansok.MundansokApplication;
import dev.codesgy.mundansok.support.FakeAccountMailer;
import dev.codesgy.mundansok.support.FakeNetwork;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 서버 두 대(같은 Redis · 같은 DB)를 실제로 띄워, 한 대에서 만든 로그인 세션 · 실패 기록을 다른 대가 그대로 보는지 확인한다 (ADR 0009).
 * Redis가 있어야 해서 MUNDANSOK_TEST_REDIS_HOST가 있을 때만 돈다
 */
@EnabledIfEnvironmentVariable(named = "MUNDANSOK_TEST_REDIS_HOST", matches = ".+")
class MultiServerSessionTest {

    private static final String PASSWORD = "correct-horse-42";

    static ConfigurableApplicationContext serverA;
    static ConfigurableApplicationContext serverB;

    static ConfigurableApplicationContext start() {
        // 명령행 인자로 넘겨야 application-redis.yaml의 기본값(localhost:6379)보다 앞선다
        return new SpringApplicationBuilder(MundansokApplication.class, FakeNetwork.class)
                .profiles("redis")
                .run("--server.port=0",
                        // 두 서버가 한 JVM 안에서 같은 메모리 DB를 쓴다
                        "--spring.datasource.url=jdbc:h2:mem:mundansok-cluster;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                        "--spring.data.redis.host=" + System.getenv("MUNDANSOK_TEST_REDIS_HOST"),
                        "--spring.data.redis.port=" + System.getenv().getOrDefault("MUNDANSOK_TEST_REDIS_PORT", "6379"));
    }

    @BeforeAll
    static void startServers() {
        serverA = start();
        serverB = start();
    }

    @AfterAll
    static void stopServers() {
        if (serverB != null) serverB.close();
        if (serverA != null) serverA.close();
    }

    static String base(ConfigurableApplicationContext server) {
        return "http://localhost:" + ((WebServerApplicationContext) server).getWebServer().getPort();
    }

    /** 쿠키를 들고 다니는 브라우저 하나. 쿠키는 포트와 상관없이 localhost에 붙어 두 서버에 같이 간다 */
    static class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

        String xsrf() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("XSRF-TOKEN")).map(HttpCookie::getValue).findFirst().orElse("");
        }

        HttpResponse<String> get(ConfigurableApplicationContext server, String path) throws Exception {
            return http.send(HttpRequest.newBuilder(URI.create(base(server) + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(ConfigurableApplicationContext server, String path, String json) throws Exception {
            if (xsrf().isEmpty()) get(server, "/api/auth/csrf");
            return http.send(HttpRequest.newBuilder(URI.create(base(server) + path))
                    .header("Content-Type", "application/json")
                    .header("X-XSRF-TOKEN", xsrf())
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    static String verifiedMember() {
        String email = "cluster-" + System.nanoTime() + "@example.com";
        String hash = serverA.getBean(PasswordEncoder.class).encode(PASSWORD);
        Timestamp now = Timestamp.from(Instant.now());
        serverA.getBean(JdbcTemplate.class).update(
                "INSERT INTO member (email, password_hash, created_at, password_changed_at, email_verified_at) VALUES (?, ?, ?, ?, ?)",
                email, hash, now, now, now);
        return email;
    }

    static String credentials(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    void A에서_로그인한_세션으로_B를_쓰고_B에서_비밀번호를_바꾸면_A의_세션도_끊긴다() throws Exception {
        String email = verifiedMember();
        Browser browser = new Browser();

        assertThat(browser.post(serverA, "/api/auth/login", credentials(email, PASSWORD)).statusCode()).isEqualTo(200);
        assertThat(browser.get(serverB, "/api/auth/me").statusCode()).isEqualTo(200);
        assertThat(browser.get(serverB, "/api/domains").statusCode()).isEqualTo(200);

        // 재설정 링크는 B에서 요청하고, 다른 브라우저가 A에서 쓴다
        Browser mailbox = new Browser();
        assertThat(mailbox.post(serverB, "/api/auth/password-reset/request", "{\"email\":\"" + email + "\"}").statusCode()).isEqualTo(202);
        String token = serverB.getBean(FakeAccountMailer.class).lastTokenFor(email);
        assertThat(mailbox.post(serverA, "/api/auth/password-reset/confirm",
                "{\"token\":\"" + token + "\",\"password\":\"brand-new-secret-77\"}").statusCode()).isEqualTo(204);

        // 처음 브라우저의 세션은 어느 서버에서도 끊긴다
        assertThat(browser.get(serverA, "/api/auth/me").statusCode()).isEqualTo(401);
        assertThat(browser.get(serverB, "/api/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void 로그인_실패_기록을_두_서버가_함께_센다() throws Exception {
        String email = verifiedMember();
        Browser browser = new Browser();
        // 기본 정책: 같은 (이메일, IP)로 5번까지는 바로 시도. 서버를 번갈아 써도 함께 센다
        for (int i = 0; i < 5; i++) {
            var server = i % 2 == 0 ? serverA : serverB;
            assertThat(browser.post(server, "/api/auth/login", credentials(email, "wrong-password-" + i)).statusCode()).isEqualTo(401);
        }
        HttpResponse<String> blocked = browser.post(serverB, "/api/auth/login", credentials(email, PASSWORD));
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("Retry-After")).isPresent();
    }
}
