package dev.codesgy.mundansok.member;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, Long> {

    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

    /** 아직 안 쓴 토큰이면 사용 시각을 남기고 1을, 이미 쓴 토큰이면 0을 돌려준다 */
    @Modifying
    @Query("UPDATE EmailVerificationToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL")
    int markUsedIfUnused(@Param("id") Long id, @Param("now") Instant now);

    /** 새 확인 링크를 보내면 그 회원의 아직 안 쓴 링크를 지운다 */
    @Modifying
    @Query("DELETE FROM EmailVerificationToken t WHERE t.memberId = :memberId AND t.usedAt IS NULL")
    void deleteUnusedByMemberId(@Param("memberId") Long memberId);

    @Modifying
    @Query("DELETE FROM EmailVerificationToken t WHERE t.memberId = :memberId")
    void deleteByMemberId(@Param("memberId") Long memberId);
}
