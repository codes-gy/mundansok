package dev.codesgy.mundansok.domain;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.config.DomainProperties;
import dev.codesgy.mundansok.net.DnsResolver;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import dev.codesgy.mundansok.member.MemberWithdrawn;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DomainService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final DomainRepository domains;
    private final DomainOwnershipRepository ownerships;
    private final DnsResolver dns;
    private final Clock clock;
    private final DomainProperties properties;

    public DomainService(DomainRepository domains, DomainOwnershipRepository ownerships, DnsResolver dns, Clock clock,
            DomainProperties properties) {
        this.domains = domains;
        this.ownerships = ownerships;
        this.dns = dns;
        this.clock = clock;
        this.properties = properties;
    }

    /**
     * 회원이 도메인을 등록한다. 같은 회원이 다시 등록하면 기존 인증 값을 그대로 돌려주고,
     * 다른 회원이 이미 등록한 도메인이면 같은 도메인에 이 회원만의 인증 값을 새로 만든다.
     * 같은 이름이 동시에 들어오면 둘 다 "없음"을 보고 저장해 유니크 제약에 걸린다. 그때는 먼저 저장된 행을 다시 읽어 돌려준다.
     * 실패한 저장이 이 메서드의 트랜잭션을 망가뜨리지 않도록 바깥 트랜잭션을 두지 않고, 저장 · 조회를 각각의 트랜잭션으로 돌린다
     */
    public DomainOwnership register(String input, Long memberId) {
        String name = DomainNames.normalize(input);
        Domain domain = domains.findByName(name).orElseGet(() -> {
            try {
                return domains.saveAndFlush(new Domain(name, clock.instant()));
            } catch (DataIntegrityViolationException e) {
                return domains.findByName(name).orElseThrow(() -> e);
            }
        });
        return ownerships.findByDomainIdAndMemberId(domain.getId(), memberId).orElseGet(() -> {
            try {
                return ownerships.saveAndFlush(new DomainOwnership(domain, memberId, newToken(), clock.instant()));
            } catch (DataIntegrityViolationException e) {
                return ownerships.findByDomainIdAndMemberId(domain.getId(), memberId).orElseThrow(() -> e);
            }
        });
    }

    /** _mundansok-verify.<도메인> TXT 레코드에 이 회원의 값이 있으면 소유를 인증한다 */
    @Transactional
    public DomainOwnership verify(Long domainId, Long memberId) {
        DomainOwnership ownership = ownership(domainId, memberId);
        if (isVerified(ownership)) return ownership;

        if (!hasVerificationRecord(ownership)) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_RECORD_NOT_FOUND",
                    ownership.verificationRecordName() + " TXT 레코드에서 인증 값을 찾지 못했습니다. DNS 반영에는 몇 분이 걸릴 수 있어요");
        }
        ownership.markVerified(clock.instant());
        return ownership;
    }

    /** 회원이 등록한 도메인. 등록하지 않은 회원에게는 없는 도메인과 같은 404 — 남의 도메인 id가 있는지 알려 주지 않는다 */
    @Transactional
    public DomainOwnership ownership(Long domainId, Long memberId) {
        return findOwnership(domainId, memberId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DOMAIN_NOT_FOUND", "등록되지 않은 도메인입니다"));
    }

    @Transactional
    public Optional<DomainOwnership> findOwnership(Long domainId, Long memberId) {
        if (memberId == null) return Optional.empty();
        return ownerships.findByDomainIdAndMemberId(domainId, memberId);
    }

    /** 회원이 등록한 도메인 목록 (등록한 순서) */
    @Transactional(readOnly = true)
    public List<DomainOwnership> mine(Long memberId) {
        return ownerships.findByMemberIdOrderByCreatedAtAsc(memberId);
    }

    /** 소유 인증이 아직 유효한지. 인증한 지 verification-ttl이 지나면 다시 확인해야 한다 */
    public boolean isVerified(DomainOwnership ownership) {
        return wasVerifiedAt(ownership, clock.instant());
    }

    /** 그 시각에 소유 인증이 유효했는지 */
    public boolean wasVerifiedAt(DomainOwnership ownership, Instant at) {
        Instant verifiedAt = ownership.getVerifiedAt();
        return verifiedAt != null && at.isBefore(verifiedAt.plus(properties.verificationTtl()));
    }

    /**
     * 점검 · 결과 조회 전에 소유 인증을 확인한다. 한 번도 인증하지 않았으면 거절하고, 유효 기간이 지났으면 TXT 레코드를 다시 본다.
     * 레코드가 남아 있으면 인증 시각을 갱신하고, 없으면 거절한다 — 도메인 주인이 바뀌었거나 레코드를 지운 경우.
     * 호출한 쪽의 트랜잭션 안에서 갱신한다
     */
    @Transactional
    public void requireVerified(DomainOwnership ownership) {
        if (ownership.getVerifiedAt() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DOMAIN_NOT_VERIFIED", "도메인 소유 인증을 먼저 마쳐 주세요");
        }
        if (isVerified(ownership)) return;
        if (!hasVerificationRecord(ownership)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DOMAIN_VERIFICATION_EXPIRED",
                    "소유 인증이 만료됐어요. " + ownership.verificationRecordName() + " TXT 레코드를 다시 넣고 인증해 주세요");
        }
        ownership.markVerified(clock.instant());
    }

    private boolean hasVerificationRecord(DomainOwnership ownership) {
        try {
            return dns.txt(ownership.verificationRecordName()).stream()
                    .anyMatch(value -> value.trim().equals(ownership.verificationRecordValue()));
        } catch (IllegalStateException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "DNS_UNAVAILABLE", "DNS를 조회하지 못했습니다. 잠시 후 다시 시도해 주세요");
        }
    }

    /**
     * 도메인 행을 잠그고 가져온다. 호출한 트랜잭션이 끝날 때까지 같은 도메인을 잠그려는 다른 요청은 기다린다.
     * 점검 요청의 "최근 점검 확인 → 새 점검 저장"을 도메인마다 한 번에 하나씩만 돌게 하려는 것 (회원이 여럿이어도 도메인 단위)
     */
    @Transactional
    public Domain getForUpdate(Long id) {
        return domains.findByIdForUpdate(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DOMAIN_NOT_FOUND", "등록되지 않은 도메인입니다"));
    }

    /**
     * 이 회원의 매주 자동 점검과 메일 알림을 켜거나 끈다 (ADR 0011). 켜려면 소유 인증이 유효해야 하고, 끄는 것은 언제나 된다.
     * 예약이 없던 도메인이면 곧 첫 점검을 한다. 이미 있으면 그대로 두어, 껐다 켜서 점검을 앞당길 수 없다
     */
    @Transactional
    public DomainOwnership setWeeklyScan(Long domainId, Long memberId, boolean enabled) {
        DomainOwnership ownership = ownership(domainId, memberId);
        if (enabled) {
            requireVerified(ownership);
            domains.startAutoScan(domainId, clock.instant());
            ownership = ownership(domainId, memberId); // 위 UPDATE가 영속성 컨텍스트를 비웠다
        }
        ownership.setWeeklyScan(enabled);
        return ownership;
    }

    /** 자동 점검할 때가 된 도메인, 오래 기다린 것부터 */
    @Transactional(readOnly = true)
    public List<Long> dueForAutoScan(int limit) {
        return domains.findDueForAutoScan(clock.instant(), Limit.of(limit));
    }

    /**
     * 때가 된 도메인의 자동 점검을 이 서버가 맡는다. 행을 잠그고 다시 확인하므로 여러 서버가 불러도 한 곳만 참을 받는다.
     * 다음 시각을 leaseUntil로 미뤄 두어, 맡은 서버가 죽으면 그때 다른 서버가 다시 맡는다. 켠 회원이 없으면 예약을 지운다
     */
    @Transactional
    public boolean claimAutoScan(Long domainId, Instant leaseUntil) {
        Domain domain = getForUpdate(domainId);
        Instant next = domain.getNextAutoScanAt();
        if (next == null || next.isAfter(clock.instant())) return false;
        boolean wanted = !weeklyScanOwners(domainId).isEmpty();
        domain.scheduleAutoScan(wanted ? leaseUntil : null);
        return wanted;
    }

    @Transactional
    public void scheduleAutoScan(Long domainId, Instant at) {
        getForUpdate(domainId).scheduleAutoScan(at);
    }

    /** 이 도메인의 자동 점검을 켠 회원들 */
    @Transactional(readOnly = true)
    public List<DomainOwnership> weeklyScanOwners(Long domainId) {
        return ownerships.findByDomainIdAndWeeklyScanTrue(domainId);
    }

    /**
     * 자동 점검을 켠 회원들의 소유 인증을 확인한다(유효 기간이 지났으면 TXT를 다시 본다). 유효한 회원이 하나라도 있으면 참.
     * 아무도 확인되지 않았는데 DNS 장애 때문이면 502를 던진다. 소유가 사라진 것과 구분해 곧 다시 해 보게 한다
     */
    @Transactional
    public boolean renewWeeklyScanOwners(Long domainId) {
        boolean verified = false;
        ApiException dnsFailure = null;
        for (DomainOwnership ownership : weeklyScanOwners(domainId)) {
            try {
                requireVerified(ownership);
                verified = true;
            } catch (ApiException e) {
                if (e.status() == HttpStatus.BAD_GATEWAY) dnsFailure = e;
            }
        }
        if (!verified && dnsFailure != null) throw dnsFailure;
        return verified;
    }

    private static String newToken() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * 탈퇴한 회원의 소유 인증을 지운다 (ADR 0008). 도메인 행은 다른 회원이 함께 쓰고 점검 기록 · 쿨다운이 붙어 있어 남긴다
     */
    @EventListener
    public void onWithdrawn(MemberWithdrawn event) {
        ownerships.deleteByMemberId(event.memberId());
    }
}
