package dev.codesgy.mundansok.support;

import dev.codesgy.mundansok.net.TlsInfo;
import dev.codesgy.mundansok.net.TlsInspector;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;

/** 스프링 컨텍스트 테스트에서 실제 네트워크 대신 쓰는 가짜 DNS · HTTP · TLS · 메일. @Import로 붙인다 */
@TestConfiguration
public class FakeNetwork {

    @Bean
    @Primary
    public FakeDnsResolver fakeDns() {
        return new FakeDnsResolver();
    }

    @Bean
    @Primary
    public FakeHttpProbe fakeProbe() {
        return new FakeHttpProbe();
    }

    /** 계정 메일(재설정 · 가입 확인 · 이미 가입 안내)은 보내지 않고 모아 두기만 한다 */
    @Bean
    @Primary
    public FakeAccountMailer fakeMailer() {
        return new FakeAccountMailer();
    }

    /** 메일은 원래 커밋 뒤 별도 스레드로 보낸다. 테스트에서는 바로 보내 결과를 곧바로 확인한다 */
    @Bean
    @Qualifier("mail")
    @Primary
    public TaskExecutor syncMailExecutor() {
        return new SyncTaskExecutor();
    }

    @Bean
    @Primary
    public TlsInspector fakeTls() {
        return host -> new TlsInfo("TLSv1.3", Instant.now().plus(Duration.ofDays(90)), true, null);
    }
}
