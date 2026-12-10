package dev.codesgy.mundansok.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DomainRepository extends JpaRepository<Domain, Long> {

    Optional<Domain> findByName(String name);

    /** 도메인 행에 쓰기 잠금(SELECT ... FOR UPDATE)을 건다. 같은 도메인의 점검 요청을 한 줄로 세우는 데 쓴다 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Domain d WHERE d.id = :id")
    Optional<Domain> findByIdForUpdate(@Param("id") Long id);
}
