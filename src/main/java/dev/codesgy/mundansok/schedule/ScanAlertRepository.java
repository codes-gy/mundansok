package dev.codesgy.mundansok.schedule;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ScanAlertRepository extends JpaRepository<ScanAlert, Long> {

    @Query("SELECT a.id FROM ScanAlert a WHERE a.status = PENDING AND a.nextAttemptAt <= :now ORDER BY a.id")
    List<Long> findDueIds(@Param("now") Instant now, Limit limit);

    /** 보낼 차례인 알림을 이 서버가 맡는다. 여러 서버가 동시에 불러도 한 곳만 1을 받는다 */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE ScanAlert a SET a.status = SENDING, a.attempts = a.attempts + 1, a.unsubscribeTokenHash = :tokenHash
            WHERE a.id = :id AND a.status = PENDING AND a.nextAttemptAt <= :now""")
    int claim(@Param("id") Long id, @Param("tokenHash") String tokenHash, @Param("now") Instant now);

    Optional<ScanAlert> findByUnsubscribeTokenHash(String tokenHash);

    @Modifying
    @Query("DELETE FROM ScanAlert a WHERE a.memberId = :memberId")
    int deleteByMemberId(@Param("memberId") Long memberId);
}
