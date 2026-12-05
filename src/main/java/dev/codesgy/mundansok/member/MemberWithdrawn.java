package dev.codesgy.mundansok.member;

/**
 * 회원이 탈퇴하는 중. 회원 행을 지우기 직전, 같은 트랜잭션 안에서 동기로 발행한다.
 * 다른 패키지(도메인 · 점검)가 이 회원의 데이터를 ADR 0008대로 지우거나 익명으로 만든다. 하나라도 실패하면 탈퇴 전체가 롤백된다
 */
public record MemberWithdrawn(Long memberId) {}
