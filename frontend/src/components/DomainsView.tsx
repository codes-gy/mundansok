"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { ApiError, type DomainResponse, listDomains, loginPath, scanPath } from "@/lib/api";
import { DomainForm } from "./DomainForm";
import { SiteHeader } from "./SiteHeader";

const STATUS_LABEL = { QUEUED: "대기 중", RUNNING: "점검 중", DONE: "완료", FAILED: "실패" } as const;

const dateFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short" });

/** 로그인한 회원이 등록한 도메인. 인증 상태와 최근 점검을 보여 준다 */
export function DomainsView() {
  const router = useRouter();
  const [domains, setDomains] = useState<DomainResponse[] | null>(null);
  const [error, setError] = useState<string | null>(null);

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

        <DomainForm />

        {error && (
          <p role="alert" className="field__error">
            {error}
          </p>
        )}
        {!domains && !error && <p className="muted">불러오는 중이에요…</p>}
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
                    ? `최근 점검 · ${dateFormat.format(new Date(domain.lastScan.createdAt))} · ${STATUS_LABEL[domain.lastScan.status]}${
                        domain.lastScan.score !== null ? ` · ${domain.lastScan.score}점` : ""
                      }`
                    : "아직 점검하지 않았어요"}
                </p>
                <div className="actions">
                  {domain.lastScan && (
                    <Link href={scanPath(domain.lastScan.id, null, domain.name)} className="button button--outline">
                      결과 보기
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
