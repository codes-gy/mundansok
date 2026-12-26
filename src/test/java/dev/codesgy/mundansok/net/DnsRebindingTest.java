package dev.codesgy.mundansok.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.codesgy.mundansok.config.ScanProperties;
import dev.codesgy.mundansok.support.FakeSystemDns;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 첫 조회에는 공인 IP, 두 번째 조회에는 127.0.0.1을 주는 DNS로 내부 서버에 닿는지 실제 소켓으로 확인한다.
 * 연결 부분을 가짜로 바꾸지 않는다. 내부 서버는 이 테스트가 127.0.0.1에 띄우고, 공인 IP는 문서용 대역(203.0.113.0/24)이라 응답이 없다
 */
class DnsRebindingTest {

    private static final ScanProperties PROPERTIES =
            new ScanProperties(Duration.ofMinutes(10), Duration.ofSeconds(1), "MundansokTest/1.0", Duration.ofMinutes(15));

    private final AtomicInteger internalHits = new AtomicInteger();
    private ServerSocket internal;

    @BeforeEach
    void startInternalServer() throws IOException {
        internal = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        Thread.ofVirtual().start(() -> {
            while (!internal.isClosed()) {
                try (Socket client = internal.accept()) {
                    internalHits.incrementAndGet();
                    client.getInputStream().read(new byte[1024]);
                    client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\nsecret".getBytes(StandardCharsets.ISO_8859_1));
                } catch (IOException e) {
                    // 서버를 닫으면 끝난다
                }
            }
        });
    }

    @AfterEach
    void stopInternalServer() throws IOException {
        internal.close();
    }

    @Test
    void 두_번째_조회가_127_0_0_1이어도_내부_서버에_닿지_않는다() {
        FakeSystemDns.answerInTurn("rebind.dns.test", "203.0.113.10", "127.0.0.1");
        JdkHttpProbe probe = new JdkHttpProbe(PROPERTIES, new AddressGuard());

        HttpResult[] leaked = new HttpResult[1];
        Throwable error = catchThrowable(() ->
                leaked[0] = probe.get("http://rebind.dns.test:" + internal.getLocalPort() + "/", Map.of()));

        assertThat(internalHits).as("내부 서버가 받은 연결 수").hasValue(0);
        assertThat(leaked[0]).isNull();
        assertThat(error).isInstanceOf(java.io.UncheckedIOException.class); // 검사한 공인 IP로만 연결하려다 시간 초과
        assertThat(FakeSystemDns.lookups("rebind.dns.test")).as("이름을 푼 횟수").isEqualTo(1);
    }
}
