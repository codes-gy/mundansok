package dev.codesgy.mundansok.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DomainOwnershipRepository extends JpaRepository<DomainOwnership, Long> {

    Optional<DomainOwnership> findByDomainIdAndMemberId(Long domainId, Long memberId);

    List<DomainOwnership> findByMemberIdOrderByCreatedAtAsc(Long memberId);
}
