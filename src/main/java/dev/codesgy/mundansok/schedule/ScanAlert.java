package dev.codesgy.mundansok.schedule;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/** 자동 점검 하나에 대해 회원 한 명에게 보낼 메일과 그 발송 기록. 이메일 주소와 본문은 담지 않는다 */
@Entity
public class ScanAlert {

    enum Status {
        /** 보낼 차례를 기다린다 */
        PENDING,
        /** 한 서버가 맡아 보내는 중. 이 상태로 서버가 죽으면 보냈는지 알 수 없어 다시 보내지 않는다 */
        SENDING,
        SENT,
        FAILED,
        /** 보내기 전에 회원이 껐거나 소유 인증이 사라졌다 */
        SKIPPED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long scanId;

    @Column(nullable = false)
    private Long memberId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    /** 메일의 수신 거부 링크 토큰 SHA-256(hex). 원문은 메일에만 있다 */
    private String unsubscribeTokenHash;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant sentAt;

    protected ScanAlert() {}

    ScanAlert(Long scanId, Long memberId, Instant createdAt) {
        this.scanId = scanId;
        this.memberId = memberId;
        this.status = Status.PENDING;
        this.nextAttemptAt = createdAt;
        this.createdAt = createdAt;
    }

    void sent(Instant at) {
        this.status = Status.SENT;
        this.sentAt = at;
    }

    void failed() {
        this.status = Status.FAILED;
    }

    void skipped() {
        this.status = Status.SKIPPED;
    }

    void retryAt(Instant at) {
        this.status = Status.PENDING;
        this.nextAttemptAt = at;
    }

    Long getScanId() {
        return scanId;
    }

    Long getMemberId() {
        return memberId;
    }

    int getAttempts() {
        return attempts;
    }
}
