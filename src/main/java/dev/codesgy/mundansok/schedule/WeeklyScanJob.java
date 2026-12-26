package dev.codesgy.mundansok.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 정해진 간격으로 때가 된 자동 점검을 시작하고, 끝난 자동 점검의 알림을 보낸다. 서버마다 돌아도 일은 DB에서 한 서버만 가져간다 */
@Component
@EnableScheduling
// 빈 값도 켜진 것으로 본다. ConditionalOnProperty는 빈 값을 꺼진 것으로 읽는다
@ConditionalOnExpression("!'${mundansok.schedule.enabled:true}'.trim().equalsIgnoreCase('false')")
public class WeeklyScanJob {

    private static final Logger log = LoggerFactory.getLogger(WeeklyScanJob.class);

    private final WeeklyScanStarter starter;
    private final ScanAlertService alerts;

    public WeeklyScanJob(WeeklyScanStarter starter, ScanAlertService alerts) {
        this.starter = starter;
        this.alerts = alerts;
    }

    @Scheduled(initialDelayString = "${mundansok.schedule.poll-interval:1m}", fixedDelayString = "${mundansok.schedule.poll-interval:1m}")
    public void tick() {
        // 하나가 실패해도 나머지는 돈다
        run("자동 점검 시작", starter::startDueScans);
        run("알림 만들기", alerts::createAlerts);
        run("알림 메일 발송", alerts::sendAlerts);
    }

    private static void run(String step, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.error("{} 단계가 실패했습니다. 다음 차례에 다시 합니다", step, e);
        }
    }
}
