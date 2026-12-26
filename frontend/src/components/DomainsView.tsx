"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { ApiError, type DomainResponse, listDomains, loginPath, resendVerification, scanPath } from "@/lib/api";
import { SCAN_STATUS_LABEL } from "@/lib/checks";
import { DomainForm } from "./DomainForm";
import { SiteHeader } from "./SiteHeader";
import { WeeklyScanToggle } from "./WeeklyScanToggle";

const dateFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short" });

/** 로그인한 회원이 등록한 도메인. 인증 상태와 최근 점검을 보여 준다 */
export function DomainsView() {
  const router = useRouter();
  const [domains, setDomains] = useState<DomainResponse[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [unverified, setUnverified] = useState(false);

  useEffect(() => {
    let cancelled = false;
    listDomains()
      .then((result) => {
        if (!cancelled) setDomains(result);
      })
      .catch((e) => {
        if (cancelled) return;
        if (e instanceof ApiError && e.status === 401) {
          router.replace(loginPath("/domains"));
          return;
        }
        if (e instanceof ApiError && e.code === "EMAIL_NOT_VERIFIED") {
          setUnverified(true);
          return;
        }
        setError(e instanceof ApiError ? e.message : "도메인 목록을 불러오지 못했어요");
      });
    return () => {
      cancelled = true;
    };
  }, [router]);

  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">
        <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <h1 className="title">내 도메인</h1>
          <p className="lead">
            소유 인증은 회원마다 따로 해요. 같은 도메인을 동료가 이미 인증했어도, 내 인증 값을 TXT 레코드에 넣어야 점검하고
            결과를 볼 수 있어요.
          </p>
        </div>

        {unverified ? <VerifyEmailNotice /> : <DomainForm />}

        {error && (
          <p role="alert" className="field__error">
            {error}
          </p>
        )}
        {!domains && !error && !unverified && <p className="muted">불러오는 중이에요…</p>}
        {domains && domains.length === 0 && <p className="muted">아직 등록한 도메인이 없어요.</p>}

        {domains && domains.length > 0 && (
          <ul className="domain-list">
            {domains.map((domain) => (
              <li key={domain.id} className="card domain-list__item">
                <div className="domain-list__head">
                  <span className="mono domain-list__name">{domain.name}</span>
                  <span className={domain.verified ? "badge badge--ok" : "badge badge--muted"}>
                    {domain.verified ? "인증됨" : domain.verifiedAt ? "인증 만료" : "인증 전"}
                  </span>
                </div>
                <p className="muted domain-list__meta">
                  {domain.lastScan
                    ? `최근 점검 · ${dateFormat.format(new Date(domain.lastScan.createdAt))} · ${SCAN_STATUS_LABEL[domain.lastScan.status]}${
                        domain.lastScan.score !== null ? ` · ${domain.lastScan.score}점` : ""
                      }`
                    : domain.verified
                      ? "아직 점검하지 않았어요"
                      : domain.verifiedAt
                        ? "인증 유효 기간이 지났어요. 점검 이력을 열면 TXT 레코드를 다시 확인하고, 남아 있으면 바로 볼 수 있어요."
                        : "소유 인증을 마치면 점검하고 결과를 볼 수 있어요"}
                </p>
                <WeeklyScanToggle domain={domain} />
                <div className="actions">
                  {domain.lastScan && (
                    <Link href={scanPath(domain.lastScan.id, null, domain.name)} className="button button--outline">
                      결과 보기
                    </Link>
                  )}
                  {/* 만료된 회원도 이력을 열면 서버가 TXT를 다시 확인해, 레코드가 남아 있으면 인증을 갱신한다 */}
                  {(domain.lastScan || (!domain.verified && domain.verifiedAt)) && (
                    <Link href={`/domains/${domain.id}`} className="button button--outline">
                      점검 이력
                    </Link>
                  )}
                  <Link href={`/verify?domain=${encodeURIComponent(domain.name)}`} className="link-button">
                    {domain.verified ? "점검하기" : "소유 인증하기"}
                  </Link>
                </div>
              </li>
            ))}
          </ul>
        )}
      </main>
    </>
  );
}

/** 이메일 확인 전: 도메인 기능 대신 확인 메일 안내와 다시 보내기 */
function VerifyEmailNotice() {
  const [state, setState] = useState<"idle" | "pending" | "sent" | "error">("idle");

  async function onResend() {
    setState("pending");
    try {
      await resendVerification();
      setState("sent");
    } catch {
      setState("error");
    }
  }

  return (
    <div role="status" className="card auth-notice">
      <strong>이메일 확인을 마쳐 주세요</strong>
      <span>가입할 때 보낸 확인 메일의 링크를 누르면 도메인을 등록하고 점검할 수 있어요.</span>
      {state === "sent" && <span>확인 메일을 다시 보냈어요. 1시간에 3통까지 보낼 수 있어요.</span>}
      {state === "error" && <span className="field__error">확인 메일을 보내지 못했어요. 잠시 뒤에 다시 시도해 주세요.</span>}
      <div className="actions">
        <button type="button" className="button button--outline" onClick={onResend} disabled={state === "pending"}>
          {state === "pending" ? "보내는 중…" : "확인 메일 다시 받기"}
        </button>
      </div>
    </div>
  );
}
