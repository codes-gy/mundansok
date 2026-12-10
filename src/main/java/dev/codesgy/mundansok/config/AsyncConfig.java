package dev.codesgy.mundansok.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class AsyncConfig {

    /**
     * 점검은 외부 응답을 기다리는 일이 대부분이라 요청 스레드와 분리해 작은 풀에서 돌린다.
     * ThreadPoolTaskExecutor 타입으로 노출해야 Spring Boot가 executor.* 지표(name=scanExecutor)를 자동으로 붙인다.
     * 대기열까지 가득 차면 execute가 TaskRejectedException을 던진다 → ScanService가 503으로 돌려보낸다.
     */
    @Bean
    public ThreadPoolTaskExecutor scanExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("scan-");
        executor.initialize();
        return executor;
    }

    /**
     * 계정 메일 발송 풀 (MailOutbox). 요청 스레드가 SMTP 응답을 기다리지 않게 분리한다(응답 시간으로 가입 여부가 드러나지 않게).
     * 대기열이 가득 차면 그 메일은 버리고 로그를 남긴다 — 사용자가 재요청할 수 있다
     */
    @Bean
    @Qualifier("mail")
    public ThreadPoolTaskExecutor mailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("mail-");
        executor.initialize();
        return executor;
    }
}
