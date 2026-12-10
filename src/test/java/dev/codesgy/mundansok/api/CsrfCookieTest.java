package dev.codesgy.mundansok.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.codesgy.mundansok.support.FakeNetwork;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 화면이 쓰는 CSRF 흐름 그대로: XSRF-TOKEN 쿠키를 받아 X-XSRF-TOKEN 헤더로 돌려보낸다.
 * spring-security-test의 csrf()는 공유 CsrfFilter의 저장소를 테스트용으로 바꿔 버려 쿠키가 나오지 않게 된다.
 * 그래서 csrf()를 쓰는 테스트와 컨텍스트를 나누려고 properties로 별도 컨텍스트를 띄운다
 */
@SpringBootTest(properties = "mundansok.test.context=csrf-cookie")
@Import(FakeNetwork.class)
class CsrfCookieTest {

    @Autowired
    WebApplicationContext context;

    @Test
    void 쿠키로_받은_CSRF_토큰을_헤더로_보내면_가입할_수_있다() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var response = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isNoContent())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
                .andReturn().getResponse();
        Cookie xsrf = response.getCookie("XSRF-TOKEN");
        assertThat(xsrf.getAttribute("SameSite")).isEqualTo("Lax");

        String body = "{\"email\":\"csrf-" + System.nanoTime() + "@example.com\",\"password\":\"correct-horse-42\"}";
        // 헤더 없이 쿠키만 있으면 거절 (다른 사이트가 쿠키를 실어 보내는 경우)
        mvc.perform(post("/api/auth/signup").cookie(xsrf).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(post("/api/auth/signup").session(new MockHttpSession()).cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted());
    }
}
