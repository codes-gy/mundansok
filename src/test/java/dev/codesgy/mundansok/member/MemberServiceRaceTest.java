package dev.codesgy.mundansok.member;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.support.FakeNetwork;
import dev.codesgy.mundansok.support.FakeAccountMailer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** 동시에 들어온 로그인 · 재설정 요청이 시도 제한과 1회용 토큰을 뚫지 못하는지 (4차 리뷰) */
@SpringBootTest
@Import(FakeNetwork.class)
class MemberServiceRaceTest {

    private static final String PASSWORD = "correct-horse-42";

    @Autowired
    MemberService members;

    @Autowired
    FakeAccountMailer mailer;

    private static String unique(String prefix) {
        return prefix + "-" + System.nanoTime() + "@example.com";
    }

    /** 모든 작업을 한꺼번에 출발시키고 결과(성공이면 "OK", 실패면 오류 코드)를 모은다 */
    private static List<String> runTogether(int count, Callable<Object> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        task.call();
                        return "OK";
                    } catch (ApiException e) {
                        return e.code();
                    } catch (RuntimeException e) {
                        return e.getClass().getSimpleName();
                    }
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();
            List<String> results = new ArrayList<>();
            for (Future<String> future : futures) results.add(future.get(60, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 동시에_틀린_비밀번호를_보내도_정한_횟수까지만_비밀번호를_비교한다() throws Exception {
        String email = unique("parallel");
        members.signup(email, PASSWORD, "198.51.100.1");
        String ip = "203.0.113." + (System.nanoTime() % 200);

        List<String> results = runTogether(20, () -> members.authenticate(email, "wrong-password-1", ip));

        // 기본 설정은 같은 이메일 5번. 나머지는 비밀번호를 보지 않고 429로 막혀야 한다
        assertThat(results).filteredOn("INVALID_CREDENTIALS"::equals).hasSizeLessThanOrEqualTo(5);
        assertThat(results).filteredOn("LOGIN_TOO_MANY_ATTEMPTS"::equals).hasSizeGreaterThanOrEqualTo(15);
    }

    @Test
    void 같은_재설정_토큰을_동시에_써도_한_번만_성공한다() throws Exception {
        String email = unique("reset-race");
        members.signup(email, PASSWORD, "198.51.100.1");
        members.requestPasswordReset(email);
        String token = mailer.lastTokenFor(email);

        List<String> results = runTogether(4, () -> members.confirmPasswordReset(token, "brand-new-secret-77"));

        assertThat(results).filteredOn("OK"::equals).hasSize(1);
        assertThat(results).filteredOn("INVALID_RESET_TOKEN"::equals).hasSize(3);
    }
}
