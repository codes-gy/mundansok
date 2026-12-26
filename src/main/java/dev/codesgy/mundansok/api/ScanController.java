package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.check.Severity;
import dev.codesgy.mundansok.member.MemberPrincipal;
import dev.codesgy.mundansok.scan.Finding;
import dev.codesgy.mundansok.scan.Scan;
import dev.codesgy.mundansok.scan.ScanService;
import dev.codesgy.mundansok.scan.ScanStatus;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

    /** 결과는 위험도가 높은 것부터. accessToken(공유 링크용 조회 토큰)은 점검 요청 응답에만 담고, 조회 응답에서는 null */
    public record ScanResponse(Long id, Long domainId, ScanStatus status, Integer score, String error, Instant createdAt,
            Instant finishedAt, List<FindingResponse> findings, String accessToken) {}

    /** 공유 링크의 조회 토큰을 담는 요청 헤더. 로그인한 소유자는 없어도 된다 */
    public static final String ACCESS_TOKEN_HEADER = "X-Scan-Token";

    @PostMapping("/api/domains/{domainId}/scans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ScanResponse request(@AuthenticationPrincipal MemberPrincipal member, @PathVariable Long domainId) {
        ScanService.Requested requested = scans.request(domainId, member.id());
        return toResponse(requested.scan(), List.of(), requested.accessToken());
    }

    public record HistoryItem(Long id, ScanStatus status, Integer score, Instant createdAt, Instant finishedAt,
            boolean scheduled) {}

    public record HistoryResponse(Long domainId, String name, List<HistoryItem> scans) {}

    /** 도메인의 점검 이력, 최근 것부터 100건까지 */
    @GetMapping("/api/domains/{domainId}/scans")
    public HistoryResponse history(@AuthenticationPrincipal MemberPrincipal member, @PathVariable Long domainId) {
        ScanService.History history = scans.history(domainId, member.id());
        List<HistoryItem> items = history.scans().stream()
                .map(scan -> new HistoryItem(scan.getId(), scan.getStatus(), scan.getScore(), scan.getCreatedAt(), scan.getFinishedAt(),
                        scan.isScheduled()))
                .toList();
        return new HistoryResponse(history.domain().getId(), history.domain().getName(), items);
    }

    @GetMapping("/api/scans/{id}")
    public ScanResponse get(@AuthenticationPrincipal MemberPrincipal member, @PathVariable Long id,
            @RequestHeader(name = ACCESS_TOKEN_HEADER, required = false) String accessToken) {
        Scan scan = scans.get(id, member == null ? null : member.id(), accessToken);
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
