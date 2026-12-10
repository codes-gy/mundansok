"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { ApiError, confirmEmail } from "@/lib/api";
import { useHash } from "@/lib/useHash";
import { SiteHeader } from "./SiteHeader";

/** 가입 확인 메일의 링크(/verify-email#token=...). 토큰은 # 뒤에 있어 서버 · 프록시 로그와 Referer에 실리지 않는다 */
export function VerifyEmailView() {
  const token = new URLSearchParams(useHash().replace(/^#/, "")).get("token");
  const [state, setState] = useState<"pending" | "done" | "error">("pending");
  const [message, setMessage] = useState<string | null>(null);

  useEffect(() => {
    if (!token) return;
    let cancelled = false;
    confirmEmail(token)
      .then(() => {
        if (!cancelled) setState("done");
      })
      .catch((e) => {
        if (cancelled) return;
        setState("error");
        setMessage(e instanceof ApiError ? e.message : "이메일을 확인하지 못했어요");
      });
    return () => {
      cancelled = true;
    };
  }, [token]);

  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">
        <h1 className="title">이메일 확인</h1>
        {!token && <p className="lead">확인 링크가 올바르지 않아요. 메일에 있는 링크를 그대로 열어 주세요.</p>}
        {token && state === "pending" && <p className="muted">확인하는 중이에요…</p>}
        {state === "done" && (
          <>
            <p className="lead">이메일 확인을 마쳤어요. 이제 도메인을 등록하고 점검할 수 있어요.</p>
            <Link href="/domains" className="button" style={{ alignSelf: "flex-start" }}>
              내 도메인으로
            </Link>
          </>
        )}
        {state === "error" && (
          <>
            <p role="alert" className="field__error">
              {message}
            </p>
            <Link href="/domains" className="link-button">
              로그인해서 확인 메일 다시 받기
            </Link>
          </>
        )}
      </main>
    </>
  );
}
