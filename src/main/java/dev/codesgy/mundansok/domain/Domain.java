package dev.codesgy.mundansok.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 점검 대상 도메인(호스트 이름 하나에 한 행). 점검 기록 · 쿨다운은 도메인에 붙는다.
 * 소유 인증은 회원마다 따로 한다 → DomainOwnership
 */
@Entity
public class Domain {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    @Column(nullable = false)
    private Instant createdAt;

    /** 다음 자동 점검 시각 (ADR 0011). 자동 점검을 켠 회원이 없으면 null */
    private Instant nextAutoScanAt;

    protected Domain() {}

    public Domain(String name, Instant createdAt) {
        this.name = name;
        this.createdAt = createdAt;
    }

    /** 소유 인증 TXT 레코드를 둘 이름. 같은 이름에 회원마다 다른 값을 넣는다 */
    public String verificationRecordName() {
        return "_mundansok-verify." + name;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Instant getNextAutoScanAt() {
        return nextAutoScanAt;
    }

    /** 도메인 행을 잠근 트랜잭션에서만 부른다 (DomainService.getForUpdate) */
    public void scheduleAutoScan(Instant at) {
        this.nextAutoScanAt = at;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
