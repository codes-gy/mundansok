package dev.codesgy.mundansok.member;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /** 새 토큰을 만들거나 비밀번호를 바꾸면 그 회원의 아직 안 쓴 토큰을 모두 지운다 */
    @Modifying
    @Query("DELETE FROM PasswordResetToken t WHERE t.memberId = :memberId AND t.usedAt IS NULL")
    void deleteUnusedByMemberId(@Param("memberId") Long memberId);
}
