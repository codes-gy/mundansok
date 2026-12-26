package dev.codesgy.mundansok.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DomainRepository extends JpaRepository<Domain, Long> {

    Optional<Domain> findByName(String name);

    @Query("SELECT d.id FROM Domain d WHERE d.nextAutoScanAt <= :now ORDER BY d.nextAutoScanAt")
    List<Long> findDueForAutoScan(@Param("now") Instant now, Limit limit);

    /**
     * 예약이 없으면 지금으로 잡고, 있으면 그대로 둔다. 그대로일 때도 행을 잠그게 조건을 WHERE에 두지 않는다.
     * 잠그지 않으면 "켠 회원이 없다"며 예약을 지우는 다른 서버(claimAutoScan)와 엇갈려 켰는데 예약이 없는 상태가 된다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Domain d SET d.nextAutoScanAt = COALESCE(d.nextAutoScanAt, :now) WHERE d.id = :id")
    void startAutoScan(@Param("id") Long id, @Param("now") Instant now);

    /** 도메인 행에 쓰기 잠금(SELECT ... FOR UPDATE)을 건다. 같은 도메인의 점검 요청을 한 줄로 세우는 데 쓴다 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Domain d WHERE d.id = :id")
    Optional<Domain> findByIdForUpdate(@Param("id") Long id);
}
