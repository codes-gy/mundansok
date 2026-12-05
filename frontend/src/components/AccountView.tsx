"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { ApiError, getMe, loginPath, type Member, withdraw } from "@/lib/api";
import { SiteHeader } from "./SiteHeader";

/** 내 계정: 이메일 · 확인 상태와 탈퇴 (docs/adr/0008-member-withdrawal-data-policy.md) */
export function AccountView() {
  const router = useRouter();
  const [member, setMember] = useState<Member | null>(null);
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  useEffect(() => {
    getMe()
      .then((me) => {
        if (me) setMember(me);
        else router.replace(loginPath("/account"));
      })
      .catch(() => setError("계정 정보를 불러오지 못했어요"));
  }, [router]);

  async function onWithdraw(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!window.confirm("정말 탈퇴할까요? 내 소유 인증과 공유 링크가 모두 사라지고 되돌릴 수 없어요.")) return;
    setPending(true);
    setError(null);
    try {
      await withdraw(password);
      router.push("/");
      router.refresh();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "탈퇴하지 못했어요");
      setPending(false);
    }
  }

  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">
        <h1 className="title">내 계정</h1>
        {member && (
          <p className="lead">
            {member.email} · {member.emailVerified ? "이메일 확인됨" : "이메일 확인 전"}
          </p>
        )}

        <section className="card auth-notice" aria-labelledby="withdraw-title">
          <strong id="withdraw-title">회원 탈퇴</strong>
          <span>
            탈퇴하면 계정과 내 소유 인증, 내가 만든 공유 링크가 지워져요. 점검 기록은 같은 도메인을 인증한 다른 회원도 보는
            도메인의 기록이라 남기되, 누가 요청했는지는 지워요.
          </span>
          <form className="auth-form" onSubmit={onWithdraw} noValidate>
            <div className="field">
              <label htmlFor="password" className="field__label">
                비밀번호 확인
              </label>
              <input
                id="password"
                name="password"
                type="password"
                autoComplete="current-password"
                className="field__input"
                value={password}
                onChange={(event) => setPassword(event.target.value)}
                aria-invalid={error ? true : undefined}
              />
            </div>
            {error && (
              <p role="alert" className="field__error">
                {error}
              </p>
            )}
            <div className="actions">
              <button type="submit" className="button button--outline" disabled={pending || !password}>
                {pending ? "탈퇴하는 중…" : "탈퇴하기"}
              </button>
            </div>
          </form>
        </section>
      </main>
    </>
  );
}
