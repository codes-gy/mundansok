package dev.codesgy.mundansok.member;

import java.io.Serializable;

/** 로그인한 회원. 세션에 들어가므로 바뀌지 않는 값(id · 이메일)만 담는다 */
public record MemberPrincipal(Long id, String email) implements Serializable {}
