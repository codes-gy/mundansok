package dev.codesgy.mundansok.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import dev.codesgy.mundansok.config.ScheduleProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** .env.example을 그대로 복사하면 SCHEDULE_ENABLED가 빈 값으로 들어온다. 그래도 서버가 뜨고 자동 점검이 켜져야 한다 */
class ScheduleEnabledTest {

    @EnableConfigurationProperties(ScheduleProperties.class)
    static class Config {}

    @ParameterizedTest
    @CsvSource({"'', true", "true, true", "false, false"})
    void false일_때만_자동_점검을_끈다(String value, boolean expected) {
        new ApplicationContextRunner()
                .withUserConfiguration(Config.class, WeeklyScanJob.class)
                .withBean(WeeklyScanStarter.class, () -> mock(WeeklyScanStarter.class))
                .withBean(ScanAlertService.class, () -> mock(ScanAlertService.class))
                .withPropertyValues("mundansok.schedule.enabled=" + value, "mundansok.schedule.poll-interval=1h")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(WeeklyScanJob.class).isEmpty()).isEqualTo(!expected);
                });
    }
}
