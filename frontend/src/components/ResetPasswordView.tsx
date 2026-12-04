"use client";

import Link from "next/link";
import { useState } from "react";
import { ApiError, confirmPasswordReset, requestPasswordReset } from "@/lib/api";
import { useHash } from "@/lib/useHash";
import { SiteHeader } from "./SiteHeader";

/**
 * 비밀번호 재설정. 메일 링크(/reset-password#token=...)로 들어오면 새 비밀번호를 받고, 아니면 재설정 링크를 요청한다.
 * 토큰은 # 뒤에 있어 서버 · 프록시 로그와 Referer에 실리지 않는다
 */
export function ResetPasswordView() {
  const token = new URLSearchParams(useHash().replace(/^#/, "")).get("token");
  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">{token ? <ConfirmForm token={token} /> : <RequestForm />}</main>
    </>
  );
}

function RequestForm() {
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!email.trim()) {
      setError("이메일을 입력해 주세요");
      return;
    }
    setPending(true);
    setError(null);
    try {
      await requestPasswordReset(email.trim());
      setSent(true);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "요청을 처리하지 못했어요");
    } finally {
      setPending(false);
    }
  }

  return (
    <>
      <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
        <h1 className="title">비밀번호 재설정</h1>
        <p className="lead">가입한 이메일을 넣으면 비밀번호를 다시 정하는 링크를 보내요. 링크는 30분 동안 쓸 수 있어요.</p>
      </div>
      {sent ? (
        <div role="status" className="card auth-notice">
          <strong>요청을 받았어요</strong>
          <span>가입한 이메일이라면 재설정 링크가 가요. 메일이 안 오면 주소를 확인하고 잠시 뒤에 다시 요청해 주세요.</span>
        </div>
      ) : (
        <form className="auth-form" onSubmit={onSubmit} noValidate>
          <div className="field">
            <label htmlFor="email" className="field__label">
              이메일
            </label>
            <input
              id="email"
              name="email"
              type="email"
              autoComplete="email"
              spellCheck={false}
              className="field__input"
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              aria-invalid={error ? true : undefined}
            />
          </div>
          {error && (
            <p role="alert" className="field__error">
              {error}
            </p>
          )}
          <div className="actions">
            <button type="submit" className="button" disabled={pending}>
              {pending ? "요청하는 중…" : "재설정 링크 받기"}
            </button>
            <Link href="/login" className="link-button">
              로그인으로
            </Link>
          </div>
        </form>
      )}
      <p className="field__hint">
        메일 발송 기능은 아직 준비 중이에요. 지금은 개발 환경에서 서버 로그로만 링크를 확인할 수 있어요.
      </p>
    </>
  );
}

function ConfirmForm({ token }: { token: string }) {
  const [password, setPassword] = useState("");
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await confirmPasswordReset(token, password);
      setDone(true);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "비밀번호를 바꾸지 못했어요");
    } finally {
      setPending(false);
    }
  }

  if (done) {
    return (
      <>
        <h1 className="title">비밀번호를 바꿨어요</h1>
        <p className="lead">다른 기기에서 로그인해 둔 세션도 모두 끊었어요. 새 비밀번호로 다시 로그인해 주세요.</p>
        <Link href="/login" className="button" style={{ alignSelf: "flex-start" }}>
          로그인하기
        </Link>
      </>
    );
  }

  return (
    <>
      <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
        <h1 className="title">새 비밀번호 정하기</h1>
        <p className="lead">바꾸면 로그인해 둔 다른 세션은 모두 끊겨요.</p>
      </div>
      <form className="auth-form" onSubmit={onSubmit} noValidate>
        <div className="field">
          <label htmlFor="password" className="field__label">
            새 비밀번호
          </label>
          <input
            id="password"
            name="password"
            type="password"
            autoComplete="new-password"
            className="field__input"
            value={password}
            onChange={(event) => setPassword(event.target.value)}
            aria-invalid={error ? true : undefined}
            aria-describedby="password-hint"
          />
          <p id="password-hint" className="field__hint">
            10자 이상, 이메일과 다르게. 너무 흔한 비밀번호는 쓸 수 없어요.
          </p>
        </div>
        {error && (
          <p role="alert" className="field__error">
            {error}
          </p>
        )}
        <div className="actions">
          <button type="submit" className="button" disabled={pending}>
            {pending ? "바꾸는 중…" : "비밀번호 바꾸기"}
          </button>
        </div>
      </form>
    </>
  );
}
