package dev.codesgy.mundansok.net;

import static dev.codesgy.mundansok.net.AddressGuardTest.ip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codesgy.mundansok.config.ScanProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIMatcher;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.StandardConstants;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 검사한 IP로 연결하면서도 TLS SNI, 인증서 이름 검증, Host 헤더는 원래 이름을 쓰는지 로컬 TLS 서버로 확인한다 */
class PinnedTlsTest {

    private static final ScanProperties PROPERTIES =
            new ScanProperties(Duration.ofMinutes(10), Duration.ofSeconds(1), "MundansokTest/1.0", Duration.ofMinutes(15));
    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    static Path temp;
    static SSLContext tls;

    private ServerSocket server;
    private final List<String> sniNames = new CopyOnWriteArrayList<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<InetSocketAddress> connectedTo = new CopyOnWriteArrayList<>();

    /** 연결하려던 주소를 기록하고 로컬 서버로 잇는다 (공인 IP로 실제 요청을 보내지 않으려고) */
    private final SocketConnector toLocalServer = (address, timeout) -> {
        connectedTo.add(address);
        return SocketConnector.DIRECT.connect(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()), timeout);
    };

    @BeforeAll
    static void createCertificate() throws Exception {
        Path file = temp.resolve("tls.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "test", "-keyalg", "EC", "-validity", "30", "-dname", "CN=pinned.example.com",
                "-ext", "san=dns:pinned.example.com", "-storetype", "PKCS12", "-keystore", file.toString(),
                "-storepass", new String(PASSWORD)).redirectErrorStream(true).start();
        String output = new String(keytool.getInputStream().readAllBytes());
        assertThat(keytool.waitFor()).as(output).isZero();

        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            store.load(in, PASSWORD);
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, PASSWORD);
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("test", store.getCertificate("test"));
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        tls = SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
    }

    @BeforeEach
    void startServer() throws IOException {
        server = tls.getServerSocketFactory().createServerSocket(0, 10, InetAddress.getLoopbackAddress());
        // 핸드셰이크가 끝난 뒤에 적으면 클라이언트가 먼저 끊고 검사할 때 비어 있을 수 있어, 첫 메시지를 받을 때 적는다
        SSLParameters parameters = ((SSLServerSocket) server).getSSLParameters();
        parameters.setSNIMatchers(List.of(new SNIMatcher(StandardConstants.SNI_HOST_NAME) {
            @Override
            public boolean matches(SNIServerName name) {
                sniNames.add(new String(name.getEncoded(), StandardCharsets.US_ASCII));
                return true;
            }
        }));
        ((SSLServerSocket) server).setSSLParameters(parameters);
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try (SSLSocket client = (SSLSocket) server.accept()) {
                    client.startHandshake();
                    byte[] head = new byte[2048];
                    int n = client.getInputStream().read(head);
                    if (n > 0) requests.add(new String(head, 0, n, StandardCharsets.ISO_8859_1));
                    client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".getBytes(StandardCharsets.ISO_8859_1));
                } catch (IOException e) {
                    // 클라이언트가 인증서를 거절하면 다음 연결을 받는다
                }
            }
        });
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
    }

    private JdkHttpProbe probe() {
        return new JdkHttpProbe(PROPERTIES, new AddressGuard(host -> new InetAddress[] {ip("203.0.113.10")}), toLocalServer,
                tls.getSocketFactory());
    }

    @Test
    void HTTPS_요청은_검사한_IP로_연결하고_SNI와_Host는_원래_이름을_쓴다() {
        HttpResult result = probe().get("https://pinned.example.com/", Map.of());

        assertThat(result.bodyPrefix()).isEqualTo("ok");
        assertThat(connectedTo).containsExactly(new InetSocketAddress(ip("203.0.113.10"), 443));
        assertThat(sniNames).containsExactly("pinned.example.com");
        assertThat(requests.getFirst()).contains("\r\nHost: pinned.example.com\r\n");
    }

    @Test
    void 인증서_이름이_요청한_이름과_다르면_거절한다() {
        assertThatThrownBy(() -> probe().get("https://other.example.com/", Map.of())).isInstanceOf(UncheckedIOException.class);
        assertThat(requests).isEmpty();
    }

    @Test
    void TLS_점검도_같은_IP로만_연결하고_원래_이름을_SNI로_보낸다() {
        JdkTlsInspector inspector = new JdkTlsInspector(PROPERTIES,
                new AddressGuard(host -> new InetAddress[] {ip("203.0.113.10")}), toLocalServer);

        TlsInfo info = inspector.inspect("pinned.example.com");

        assertThat(info.hostnameValid()).isFalse(); // 자체 서명 인증서라 검증 없이 한 번 더 연결해 읽는다
        assertThat(info.notAfter()).isNotNull();
        assertThat(connectedTo).hasSize(2).containsOnly(new InetSocketAddress(ip("203.0.113.10"), 443));
        assertThat(sniNames).isNotEmpty().containsOnly("pinned.example.com");
    }

    @Test
    void 한_바이트씩_흘리는_서버도_제한_시간에_끊는다() throws IOException {
        try (ServerSocket slow = new ServerSocket(0, 10, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (Socket client = slow.accept()) {
                    client.getOutputStream().write("HTTP/1.1 200 OK\r\nX-Slow: ".getBytes(StandardCharsets.ISO_8859_1));
                    while (true) {
                        client.getOutputStream().write('a');
                        Thread.sleep(200);
                    }
                } catch (IOException | InterruptedException e) {
                    // 클라이언트가 끊으면 끝난다
                }
            });
            // 연결에만 0.8초를 쓴다. 이 시간도 제한(1초)에 들어가야 한다
            JdkHttpProbe probe = new JdkHttpProbe(PROPERTIES, new AddressGuard(host -> new InetAddress[] {ip("203.0.113.10")}),
                    (address, timeout) -> {
                        LockSupport.parkNanos(Duration.ofMillis(800).toNanos());
                        return SocketConnector.DIRECT.connect(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), slow.getLocalPort()), timeout);
                    }, tls.getSocketFactory());

            long started = System.nanoTime();
            assertThatThrownBy(() -> probe.get("http://slow.example.com/", Map.of()))
                    .isInstanceOf(UncheckedIOException.class).hasCauseInstanceOf(SocketTimeoutException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1600));
        }
    }
}
