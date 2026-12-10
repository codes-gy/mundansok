"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { getMe, logout, type Member } from "@/lib/api";

/** 머리글 오른쪽의 로그인 상태. 로그인했으면 내 도메인 · 로그아웃, 아니면 로그인 · 가입 */
export function AuthNav() {
  const router = useRouter();
  // undefined: 아직 확인 중
  const [member, setMember] = useState<Member | null | undefined>(undefined);

  useEffect(() => {
    let cancelled = false;
    getMe()
      .then((me) => {
        if (!cancelled) setMember(me);
      })
      .catch(() => {
        if (!cancelled) setMember(null);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  async function onLogout() {
    await logout().catch(() => undefined);
    setMember(null);
    router.push("/");
    router.refresh();
  }

  if (member === undefined) return null;

  if (!member) {
    return (
      <nav aria-label="계정" className="nav auth-nav">
        <Link href="/login">로그인</Link>
        <Link href="/signup">가입하기</Link>
      </nav>
    );
  }

  return (
    <nav aria-label="계정" className="nav auth-nav">
      <Link href="/domains">내 도메인</Link>
      <Link href="/account" className="auth-nav__email" title={member.email}>
        {member.email}
      </Link>
      <button type="button" className="link-button" onClick={onLogout}>
        로그아웃
      </button>
    </nav>
  );
}
