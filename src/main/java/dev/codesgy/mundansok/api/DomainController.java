package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.domain.DomainOwnership;
import dev.codesgy.mundansok.domain.DomainService;
import dev.codesgy.mundansok.member.MemberPrincipal;
import dev.codesgy.mundansok.scan.ScanService;
import dev.codesgy.mundansok.scan.ScanStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 회원의 도메인 등록 · 소유 인증 · 목록. 인증 값과 인증 상태는 회원마다 따로다 (ADR 0006) */
@RestController
@RequestMapping("/api/domains")
public class DomainController {

    private final DomainService domains;
    private final ScanService scans;

    public DomainController(DomainService domains, ScanService scans) {
        this.domains = domains;
        this.scans = scans;
    }

    public record RegisterRequest(@NotBlank @Size(max = 300) String name) {}

    /** 소유 인증 전에는 TXT 레코드 안내를 함께 준다. lastScan은 목록에서, 소유 인증이 유효한 회원에게만 채운다 */
    public record DomainResponse(Long id, String name, boolean verified, Instant verifiedAt, VerificationRecord verification,
            LastScan lastScan, boolean weeklyScan, Instant nextAutoScanAt) {

        /** verified는 인증 유효 기간까지 따진 값. 만료되면 다시 TXT 레코드 안내를 준다 */
        static DomainResponse of(DomainOwnership ownership, boolean verified, LastScan lastScan) {
            VerificationRecord record = verified
                    ? null
                    : new VerificationRecord("TXT", ownership.verificationRecordName(), ownership.verificationRecordValue());
            return new DomainResponse(ownership.getDomain().getId(), ownership.getDomain().getName(), verified,
                    ownership.getVerifiedAt(), record, lastScan, ownership.isWeeklyScan(),
                    ownership.isWeeklyScan() ? ownership.getDomain().getNextAutoScanAt() : null);
        }
    }

    public record VerificationRecord(String type, String name, String value) {}

    public record LastScan(Long id, ScanStatus status, Integer score, Instant createdAt) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DomainResponse register(@AuthenticationPrincipal MemberPrincipal member, @Valid @RequestBody RegisterRequest request) {
        DomainOwnership ownership = domains.register(request.name(), member.id());
        return DomainResponse.of(ownership, domains.isVerified(ownership), null);
    }

    @PostMapping("/{id}/verify")
    public DomainResponse verify(@AuthenticationPrincipal MemberPrincipal member, @PathVariable Long id) {
        DomainOwnership ownership = domains.verify(id, member.id());
        return DomainResponse.of(ownership, domains.isVerified(ownership), null);
    }

    public record WeeklyScanRequest(@NotNull Boolean enabled) {}

    /** 매주 자동 점검과 메일 알림을 켜거나 끈다 (ADR 0011) */
    @PutMapping("/{id}/weekly-scan")
    public DomainResponse weeklyScan(@AuthenticationPrincipal MemberPrincipal member, @PathVariable Long id,
            @Valid @RequestBody WeeklyScanRequest request) {
        DomainOwnership ownership = domains.setWeeklyScan(id, member.id(), request.enabled());
        return DomainResponse.of(ownership, domains.isVerified(ownership), null);
    }

    /**
     * 내가 등록한 도메인과 각 도메인의 최근 점검. 점검은 도메인에 붙어 있어 다른 회원이 돌린 것일 수 있으므로,
     * 상세와 이력처럼 소유 인증이 유효한 회원에게만 보여 준다. 목록에서는 TXT를 다시 조회하지 않아 만료되면 비워 둔다
     */
    @GetMapping
    public List<DomainResponse> mine(@AuthenticationPrincipal MemberPrincipal member) {
        return domains.mine(member.id()).stream()
                .map(ownership -> {
                    boolean verified = domains.isVerified(ownership);
                    return DomainResponse.of(ownership, verified, verified ? lastScan(ownership) : null);
                })
                .toList();
    }

    private LastScan lastScan(DomainOwnership ownership) {
        return scans.latest(ownership.getDomain().getId())
                .map(scan -> new LastScan(scan.getId(), scan.getStatus(), scan.getScore(), scan.getCreatedAt()))
                .orElse(null);
    }
}
