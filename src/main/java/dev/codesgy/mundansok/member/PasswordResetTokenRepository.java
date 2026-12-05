package dev.codesgy.mundansok.member;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /** 아직 안 쓴 토큰이면 사용 시각을 남기고 1을, 이미 쓴 토큰이면 0을 돌려준다. 동시에 같은 토큰을 써도 한 요청만 1을 받는다 */
    @Modifying
    @Query("UPDATE PasswordResetToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL")
    int markUsedIfUnused(@Param("id") Long id, @Param("now") Instant now);

    /** 새 토큰을 만들거나 비밀번호를 바꾸면 그 회원의 아직 안 쓴 토큰을 모두 지운다 */
    @Modifying
    @Query("DELETE FROM PasswordResetToken t WHERE t.memberId = :memberId AND t.usedAt IS NULL")
    void deleteUnusedByMemberId(@Param("memberId") Long memberId);

    @Modifying
    @Query("DELETE FROM PasswordResetToken t WHERE t.memberId = :memberId")
    void deleteByMemberId(@Param("memberId") Long memberId);
}
