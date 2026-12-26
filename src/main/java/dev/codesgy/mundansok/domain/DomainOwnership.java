package dev.codesgy.mundansok.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.time.Instant;

/**
 * 회원 한 명이 도메인 하나를 등록하고 소유를 인증한 기록.
 * 인증 값은 회원마다 다르다 — TXT 레코드는 누구나 조회할 수 있어서, 도메인마다 값이 하나면 다른 회원이 주인의 레코드로 인증할 수 있다 (ADR 0006).
 * verifiedAt이 유효 기간 안에 있어야 이 회원이 점검을 요청하고 결과를 볼 수 있다 (DomainService.isVerified)
 */
@Entity
public class DomainOwnership {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "domain_id")
    private Domain domain;

    @Column(nullable = false)
    private Long memberId;

    @Column(nullable = false)
    private String verificationToken;

    private Instant verifiedAt;

    @Column(nullable = false)
    private Instant createdAt;

    /** 매주 자동 점검과 메일 알림을 켰는지 (ADR 0011). 회원이 직접 켠 경우에만 참 */
    @Column(nullable = false)
    private boolean weeklyScan;

    protected DomainOwnership() {}

    public DomainOwnership(Domain domain, Long memberId, String verificationToken, Instant createdAt) {
        this.domain = domain;
        this.memberId = memberId;
        this.verificationToken = verificationToken;
        this.createdAt = createdAt;
    }

    public String verificationRecordName() {
        return domain.verificationRecordName();
    }

    /** 이 회원이 TXT 레코드에 넣을 값 */
    public String verificationRecordValue() {
        return "mundansok-verify=" + verificationToken;
    }

    void markVerified(Instant at) {
        this.verifiedAt = at;
    }

    public Domain getDomain() {
        return domain;
    }

    public Long getMemberId() {
        return memberId;
    }

    void setWeeklyScan(boolean weeklyScan) {
        this.weeklyScan = weeklyScan;
    }

    public boolean isWeeklyScan() {
        return weeklyScan;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }
}
