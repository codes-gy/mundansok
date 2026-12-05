package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.check.Severity;
import dev.codesgy.mundansok.scan.Finding;
import dev.codesgy.mundansok.scan.Scan;
import dev.codesgy.mundansok.scan.ScanService;
import dev.codesgy.mundansok.scan.ScanStatus;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ScanController {

    private final ScanService scans;

    public ScanController(ScanService scans) {
        this.scans = scans;
    }

    public record FindingResponse(String check, Severity severity, String title, String detail, String recommendation) {

        static FindingResponse of(Finding finding) {
            return new FindingResponse(finding.getCheckId(), finding.getSeverity(), finding.getTitle(), finding.getDetail(),
                    finding.getRecommendation());
        }
    }

    /** 결과는 위험도가 높은 것부터. accessToken은 점검 요청 응답에만 담고, 조회 응답에서는 null */
    public record ScanResponse(Long id, Long domainId, ScanStatus status, Integer score, String error, Instant createdAt,
            Instant finishedAt, List<FindingResponse> findings, String accessToken) {}

    /** 결과 조회 토큰을 담는 요청 헤더 */
    public static final String ACCESS_TOKEN_HEADER = "X-Scan-Token";

    @PostMapping("/api/domains/{domainId}/scans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ScanResponse request(@PathVariable Long domainId) {
        ScanService.Requested requested = scans.request(domainId);
        return toResponse(requested.scan(), List.of(), requested.accessToken());
    }

    @GetMapping("/api/scans/{id}")
    public ScanResponse get(@PathVariable Long id,
            @RequestHeader(name = ACCESS_TOKEN_HEADER, required = false) String accessToken) {
        Scan scan = scans.get(id, accessToken);
        List<FindingResponse> findings = scans.findingsOf(id).stream()
                .sorted(Comparator.comparing(Finding::getSeverity))
                .map(FindingResponse::of)
                .toList();
        return toResponse(scan, findings, null);
    }

    private static ScanResponse toResponse(Scan scan, List<FindingResponse> findings, String accessToken) {
        return new ScanResponse(scan.getId(), scan.getDomainId(), scan.getStatus(), scan.getScore(), scan.getError(),
                scan.getCreatedAt(), scan.getFinishedAt(), findings, accessToken);
    }
}
