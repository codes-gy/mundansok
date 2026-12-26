package dev.codesgy.mundansok.scan;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ScanRepository extends JpaRepository<Scan, Long> {

    Optional<Scan> findFirstByDomainIdOrderByCreatedAtDesc(Long domainId);

    /** 끝났지만 알릴 것이 있는지 아직 따지지 않은 자동 점검 */
    @Query("SELECT s.id FROM Scan s WHERE s.scheduled = TRUE AND s.status = :done AND s.alertCheckedAt IS NULL ORDER BY s.id")
    List<Long> findIdsAwaitingAlertCheck(@Param("done") ScanStatus done, Limit limit);

    /** 알릴 것을 따지는 일을 이 서버가 맡는다. 여러 서버가 동시에 불러도 한 곳만 1을 받는다 */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Scan s SET s.alertCheckedAt = :now WHERE s.id = :id AND s.alertCheckedAt IS NULL")
    int markAlertChecked(@Param("id") Long id, @Param("now") Instant now);

    /** 바로 앞의 자동 점검 (새로 생긴 항목을 가릴 때 견준다) */
    Optional<Scan> findFirstByDomainIdAndScheduledTrueAndStatusAndIdLessThanOrderByIdDesc(Long domainId, ScanStatus status, Long id);

    /** 도메인의 점검 이력, 최근 것부터 100건 */
    List<Scan> findFirst100ByDomainIdOrderByCreatedAtDescIdDesc(Long domainId);

    /** before 이전에 만들어졌는데 아직 끝나지 않은 점검을 한 번에 실패로 바꾼다. 바꾼 건수를 돌려준다 */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE Scan s SET s.status = :failed, s.error = :reason, s.finishedAt = :at
            WHERE s.status IN :unfinished AND s.createdAt < :before""")
    int failUnfinishedBefore(@Param("unfinished") Collection<ScanStatus> unfinished, @Param("before") Instant before,
            @Param("failed") ScanStatus failed, @Param("reason") String reason, @Param("at") Instant at);

    /** 탈퇴한 회원이 요청한 점검: 요청자를 지우고, 그 회원이 만든 공유 링크(조회 토큰)를 끊는다 (ADR 0008) */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Scan s SET s.requestedBy = NULL, s.accessTokenHash = NULL WHERE s.requestedBy = :memberId")
    int anonymizeRequestedBy(@Param("memberId") Long memberId);
}
