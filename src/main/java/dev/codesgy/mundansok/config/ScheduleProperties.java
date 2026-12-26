package dev.codesgy.mundansok.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 매주 자동 점검 설정 (ADR 0011). 켜고 끄는 mundansok.schedule.enabled는 WeeklyScanJob이 본다.
 *
 * @param pollInterval 할 일이 있는지 보는 간격
 * @param interval     자동 점검 간격
 * @param retryAfter   DNS 장애, 쿨다운, 점검 풀 포화로 점검하지 못했을 때 다시 해 보기까지의 시간
 * @param batchSize    한 번에 시작할 점검 수. 회원이 직접 누른 점검이 밀리지 않게 풀(스레드 4, 대기열 100)보다 작게 둔다
 * @param mailRetryAfter 메일 서버에 연결하지 못했을 때 다시 보내기까지의 시간
 */
@ConfigurationProperties("mundansok.schedule")
public record ScheduleProperties(@DefaultValue("1m") Duration pollInterval,
        @DefaultValue("7d") Duration interval, @DefaultValue("1h") Duration retryAfter, @DefaultValue("20") int batchSize,
        @DefaultValue("30m") Duration mailRetryAfter) {}
