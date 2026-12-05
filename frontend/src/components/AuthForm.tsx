"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useState } from "react";
import { ApiError, login, safeNext, signup } from "@/lib/api";
import { SiteHeader } from "./SiteHeader";

type Mode = "login" | "signup";

const COPY: Record<Mode, { title: string; lead: string; submit: string; pending: string }> = {
  login: {
    title: "로그인",
    lead: "도메인을 등록하고 점검하려면 로그인해 주세요.",
    submit: "로그인",
    pending: "로그인하는 중…",
  },
  signup: {
    title: "가입하기",
    lead: "이메일과 비밀번호로 가입해요. 가입하면 바로 로그인돼요.",
    submit: "가입하기",
    pending: "가입하는 중…",
  },
};

/** 이메일 + 비밀번호 로그인 · 가입. 끝나면 next(같은 사이트 경로)로, 없으면 내 도메인으로 */
export function AuthForm({ mode }: { mode: Mode }) {
  const router = useRouter();
  const params = useSearchParams();
  const next = safeNext(params.get("next"));
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const copy = COPY[mode];
  const otherQuery = params.get("next") ? `?next=${encodeURIComponent(next)}` : "";

  async function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!email.trim() || !password) {
      setError("이메일과 비밀번호를 입력해 주세요");
      return;
    }
    setPending(true);
    setError(null);
    try {
      await (mode === "login" ? login(email.trim(), password) : signup(email.trim(), password));
      router.push(next);
      router.refresh();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "요청을 처리하지 못했어요");
      setPending(false);
    }
  }

  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">
        <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <h1 className="title">{copy.title}</h1>
          <p className="lead">{copy.lead}</p>
        </div>

        <form className="auth-form" onSubmit={onSubmit} noValidate>
          <div className="field">
            <label htmlFor="email" className="field__label">
              이메일
            </label>
            <input
              id="email"
              name="email"
              type="email"
              autoComplete={mode === "login" ? "username" : "email"}
              spellCheck={false}
              className="field__input"
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              aria-invalid={error ? true : undefined}
            />
          </div>
          <div className="field">
            <label htmlFor="password" className="field__label">
              비밀번호
            </label>
            <input
              id="password"
              name="password"
              type="password"
              autoComplete={mode === "login" ? "current-password" : "new-password"}
              className="field__input"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              aria-invalid={error ? true : undefined}
              aria-describedby={mode === "signup" ? "password-hint" : undefined}
            />
            {mode === "signup" && (
              <p id="password-hint" className="field__hint">
                10자 이상, 이메일과 다르게. 너무 흔한 비밀번호는 쓸 수 없어요.
              </p>
            )}
          </div>

          {error && (
            <p role="alert" className="field__error">
              {error}
            </p>
          )}

          <div className="actions">
            <button type="submit" className="button" disabled={pending}>
              {pending ? copy.pending : copy.submit}
            </button>
            {mode === "login" ? (
              <>
                <Link href={`/signup${otherQuery}`} className="link-button">
                  가입하기
                </Link>
                <Link href="/reset-password" className="link-button">
                  비밀번호를 잊었어요
                </Link>
              </>
            ) : (
              <Link href={`/login${otherQuery}`} className="link-button">
                이미 가입했어요
              </Link>
            )}
          </div>
        </form>
      </main>
    </>
  );
}
