package dev.codesgy.mundansok.schedule;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.config.ScheduleProperties;
import dev.codesgy.mundansok.domain.DomainService;
import dev.codesgy.mundansok.scan.ScanService;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 때가 된 도메인의 자동 점검을 시작한다 (ADR 0011).
 * 먼저 도메인 행을 잠그고 다음 시각을 retry-after 뒤로 미뤄 이 서버가 맡는다. 점검을 만들 때 같은 트랜잭션에서 일주일 뒤로 넘긴다.
 * 맡은 서버가 중간에 죽으면 retry-after 뒤에 다른 서버가 다시 한다
 */
@Component
public class WeeklyScanStarter {

    private static final Logger log = LoggerFactory.getLogger(WeeklyScanStarter.class);

    private final DomainService domains;
    private final ScanService scans;
    private final ScheduleProperties properties;
    private final Clock clock;

    public WeeklyScanStarter(DomainService domains, ScanService scans, ScheduleProperties properties, Clock clock) {
        this.domains = domains;
        this.scans = scans;
        this.properties = properties;
        this.clock = clock;
    }

    public void startDueScans() {
        for (Long domainId : domains.dueForAutoScan(properties.batchSize())) {
            Instant now = clock.instant();
            if (!domains.claimAutoScan(domainId, now.plus(properties.retryAfter()))) continue;
            try {
                start(domainId, now.plus(properties.interval()));
            } catch (ApiException e) {
                // DNS 장애, 쿨다운, 점검 풀 포화. 풀 포화는 다음 시각이 이미 일주일 뒤로 넘어간 다음이라 되돌린다
                domains.scheduleAutoScan(domainId, now.plus(properties.retryAfter()));
                log.warn("자동 점검을 미룹니다: domainId={}, 이유={}", domainId, e.code());
            } catch (RuntimeException e) {
                log.error("자동 점검을 시작하지 못했습니다. 나중에 다시 합니다: domainId={}", domainId, e);
            }
        }
    }

    private void start(Long domainId, Instant next) {
        if (domains.renewWeeklyScanOwners(domainId)) {
            scans.requestScheduled(domainId, next);
        } else {
            domains.scheduleAutoScan(domainId, next);
            log.info("소유 인증이 유효한 회원이 없어 자동 점검을 건너뜁니다: domainId={}", domainId);
        }
    }
}
