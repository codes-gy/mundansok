package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.schedule.ScanAlertService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 자동 점검 알림 메일의 수신 거부. 메일을 받은 사람이 로그인 없이 끌 수 있게 토큰만 본다 */
@RestController
public class ScanAlertController {

    private final ScanAlertService alerts;

    public ScanAlertController(ScanAlertService alerts) {
        this.alerts = alerts;
    }

    public record UnsubscribeRequest(@NotBlank @Size(max = 200) String token) {}

    public record UnsubscribeResponse(String domain) {}

    @PostMapping("/api/scan-alerts/unsubscribe")
    public UnsubscribeResponse unsubscribe(@Valid @RequestBody UnsubscribeRequest request) {
        return new UnsubscribeResponse(alerts.unsubscribe(request.token()));
    }
}
