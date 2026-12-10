package dev.codesgy.mundansok.member;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/** 이메일 + 비밀번호로 가입한 회원 (FR-12). 비밀번호는 해시만 저장한다 */
@Entity
public class Member {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 소문자로 정리한 이메일 (EmailAddresses.normalize) */
    @Column(nullable = false, unique = true)
    private String email;

    /** {bcrypt}$2a$... 형식. 앞의 {id}로 알고리즘을 고르므로 나중에 다른 해시로 옮길 수 있다 */
    @Column(nullable = false)
    private String passwordHash;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant passwordChangedAt;

    /** 가입 확인 메일의 링크를 누른 시각. null이면 아직 확인 전 — 도메인 기능을 쓸 수 없다 (ADR 0007) */
    private Instant emailVerifiedAt;

    protected Member() {}

    public Member(String email, String passwordHash, Instant createdAt) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
        this.passwordChangedAt = createdAt;
    }

    void changePassword(String passwordHash, Instant at) {
        this.passwordHash = passwordHash;
        this.passwordChangedAt = at;
    }

    void markEmailVerified(Instant at) {
        if (emailVerifiedAt == null) this.emailVerifiedAt = at;
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }

    public MemberPrincipal toPrincipal() {
        return new MemberPrincipal(id, email);
    }

    public Long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    String getPasswordHash() {
        return passwordHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
