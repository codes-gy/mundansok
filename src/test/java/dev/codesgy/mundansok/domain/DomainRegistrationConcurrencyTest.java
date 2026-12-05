package dev.codesgy.mundansok.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import dev.codesgy.mundansok.support.FakeNetwork;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** 같은 도메인을 동시에 등록해도 500 없이 모두 같은 도메인을 돌려받아야 한다 */
@SpringBootTest
@Import(FakeNetwork.class)
class DomainRegistrationConcurrencyTest {

    private static final int THREADS = 16;

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @RepeatedTest(3)
    void 같은_도메인을_동시에_등록해도_모두_같은_도메인을_받는다() throws Exception {
        String name = "race-" + System.nanoTime() + ".example.com";
        String body = "{\"name\":\"" + name + "\"}";

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int i = 0; i < THREADS; i++) {
                Callable<String> call = () -> {
                    ready.countDown();
                    start.await();
                    try {
                        MvcResult result = mvc.perform(post("/api/domains").contentType(MediaType.APPLICATION_JSON).content(body))
                                .andReturn();
                        int status = result.getResponse().getStatus();
                        return status == 201
                                ? "201:" + JsonPath.read(result.getResponse().getContentAsString(), "$.id")
                                : String.valueOf(status);
                    } catch (Exception e) {
                        // 처리하지 않은 예외는 서블릿 밖으로 나가 실제 서버에서는 500이 된다
                        return "500:" + e.getClass().getSimpleName();
                    }
                };
                results.add(pool.submit(call));
            }
            ready.await();
            start.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) outcomes.add(result.get());

            Long id = jdbc.queryForObject("SELECT id FROM domain WHERE name = ?", Long.class, name);
            assertThat(outcomes).containsOnly("201:" + id);
        } finally {
            pool.shutdownNow();
        }
    }
}
