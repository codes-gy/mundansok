package dev.codesgy.mundansok.scan;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

@Entity
public class Scan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long domainId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ScanStatus status;

    private Integer score;

    private String error;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant finishedAt;

    /** 결과 조회 토큰(공유 링크)의 SHA-256(hex). null이면 토큰으로는 조회할 수 없다(회원 기능 전 점검) */
    private String accessTokenHash;

    /** 점검을 요청한 회원. 회원 기능 전에 만든 점검은 null */
    private Long requestedBy;

    /** 매주 자동 점검인지 (ADR 0011). 요청한 회원과 공유 링크가 없다 */
    @Column(nullable = false)
    private boolean scheduled;

    /** 자동 점검에서 알릴 것이 있는지 따진 시각. 한 번만 따진다 */
    private Instant alertCheckedAt;

    protected Scan() {}

    public Scan(Long domainId, Long requestedBy, Instant createdAt, String accessTokenHash) {
        this.domainId = domainId;
        this.requestedBy = requestedBy;
        this.status = ScanStatus.QUEUED;
        this.createdAt = createdAt;
        this.accessTokenHash = accessTokenHash;
    }

    static Scan scheduled(Long domainId, Instant createdAt) {
        Scan scan = new Scan(domainId, null, createdAt, null);
        scan.scheduled = true;
        return scan;
    }

    void start() {
        this.status = ScanStatus.RUNNING;
    }

    void finish(int score, Instant at) {
        this.status = ScanStatus.DONE;
        this.score = score;
        this.finishedAt = at;
    }

    void fail(String error, Instant at) {
        this.status = ScanStatus.FAILED;
        this.error = error.length() > 500 ? error.substring(0, 500) : error;
        this.finishedAt = at;
    }

    public Long getId() {
        return id;
    }

    public Long getDomainId() {
        return domainId;
    }

    public ScanStatus getStatus() {
        return status;
    }

    public Integer getScore() {
        return score;
    }

    public String getError() {
        return error;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public Long getRequestedBy() {
        return requestedBy;
    }

    public boolean isScheduled() {
        return scheduled;
    }

    String getAccessTokenHash() {
        return accessTokenHash;
    }
}
