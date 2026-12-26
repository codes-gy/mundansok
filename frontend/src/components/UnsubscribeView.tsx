"use client";

import Link from "next/link";
import { useState } from "react";
import { ApiError, unsubscribeScanAlert } from "@/lib/api";
import { useHash } from "@/lib/useHash";
import { SiteHeader } from "./SiteHeader";

/**
 * 자동 점검 알림 메일의 수신 거부 링크(/unsubscribe#token=...). 로그인하지 않아도 된다.
 * 메일 검사 프로그램이 링크를 미리 열어 꺼 버리지 않게, 열기만 해서는 바꾸지 않고 버튼을 눌러야 끈다
 */
export function UnsubscribeView() {
  const token = new URLSearchParams(useHash().replace(/^#/, "")).get("token");
  const [domain, setDomain] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onUnsubscribe() {
    if (!token) return;
    setPending(true);
    setError(null);
    try {
      setDomain((await unsubscribeScanAlert(token)).domain);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "끄지 못했어요. 잠시 후 다시 시도해 주세요");
    } finally {
      setPending(false);
    }
  }

  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">
        <h1 className="title">자동 점검 알림 끄기</h1>
        {domain ? (
          <p role="status" className="lead">
            <span className="mono">{domain}</span>의 매주 자동 점검과 메일 알림을 껐어요. 다시 받으려면 내 도메인에서 켜 주세요.
          </p>
        ) : token ? (
          <>
            <p className="lead">이 도메인의 매주 자동 점검과 메일 알림을 함께 꺼요. 다른 도메인의 설정은 그대로예요.</p>
            <button
              type="button"
              className="button"
              style={{ alignSelf: "flex-start" }}
              onClick={onUnsubscribe}
              disabled={pending}
            >
              {pending ? "끄는 중…" : "알림 끄기"}
            </button>
          </>
        ) : (
          <p className="lead">수신 거부 링크가 올바르지 않아요. 메일에 있는 링크를 그대로 열어 주세요.</p>
        )}
        {error && (
          <p role="alert" className="field__error">
            {error}
          </p>
        )}
        <Link href="/domains" className="link-button">
          내 도메인으로
        </Link>
      </main>
    </>
  );
}
