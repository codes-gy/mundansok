package dev.codesgy.mundansok.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DomainOwnershipRepository extends JpaRepository<DomainOwnership, Long> {

    Optional<DomainOwnership> findByDomainIdAndMemberId(Long domainId, Long memberId);

    List<DomainOwnership> findByMemberIdOrderByCreatedAtAsc(Long memberId);

    List<DomainOwnership> findByDomainIdAndWeeklyScanTrue(Long domainId);

    @Modifying
    @Query("DELETE FROM DomainOwnership o WHERE o.memberId = :memberId")
    int deleteByMemberId(@Param("memberId") Long memberId);
}
