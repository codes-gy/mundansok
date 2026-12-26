"use client";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { ApiError, getHistory, type HistoryResponse, loginPath, scanPath } from "@/lib/api";
import { SCAN_STATUS_LABEL } from "@/lib/checks";
import { changeText, scoreTrend } from "@/lib/trend";
import { ScoreTrend } from "./ScoreTrend";
import { SiteHeader } from "./SiteHeader";

const dateFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short" });

/** 도메인 하나의 점검 이력과 점수 추이 (FR-13). 소유 인증한 회원만 본다 */
export function HistoryView() {
  const { id } = useParams<{ id: string }>();
  const router = useRouter();
  const [history, setHistory] = useState<HistoryResponse | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    getHistory(id)
      .then((result) => {
        if (!cancelled) setHistory(result);
      })
      .catch((e) => {
        if (cancelled) return;
        if (e instanceof ApiError && e.status === 401) {
          router.replace(loginPath(`/domains/${id}`));
          return;
        }
        setError(e instanceof ApiError ? e.message : "점검 이력을 불러오지 못했어요");
      });
    return () => {
      cancelled = true;
    };
  }, [id, router]);

  const points = history ? scoreTrend(history.scans) : [];
  const last = points.at(-1);

  return (
    <>
      <SiteHeader />
      <main className="container container--narrow page">
        <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
          <Link href="/domains">내 도메인으로</Link>
          <h1 className="title history__title">{history?.name ?? "점검 이력"}</h1>
        </div>

        {error && (
          <p role="alert" className="field__error">
            {error}
          </p>
        )}
        {!history && !error && <p className="muted">불러오는 중이에요…</p>}

        {history && history.scans.length === 0 && (
          <section className="card auth-notice">
            <strong>아직 점검하지 않았어요</strong>
            <span>점검을 하면 여기에 점수와 기록이 쌓여요.</span>
            <div className="actions">
              <Link href={`/verify?domain=${encodeURIComponent(history.name)}`} className="button button--outline">
                점검하기
              </Link>
            </div>
          </section>
        )}

        {last && (
          <section className="card history__trend" aria-labelledby="trend-title">
            <div>
              <h2 id="trend-title" className="section-title">
                점수 추이
              </h2>
              <p className="muted">최근 {last.score}점. {changeText(last.score, points.at(-2)?.score)}</p>
            </div>
            <ScoreTrend points={points} />
          </section>
        )}

        {history && history.scans.length > 0 && (
          <section style={{ display: "flex", flexDirection: "column", gap: 16 }}>
            <h2 className="section-title">점검 기록</h2>
            <div className="card">
              <table className="history">
                <thead>
                  <tr>
                    <th scope="col">점검한 때</th>
                    <th scope="col">점수</th>
                    <th scope="col">
                      <span className="sr-only">결과</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {history.scans.map((scan) => (
                    <tr key={scan.id}>
                      <td>
                        {dateFormat.format(new Date(scan.createdAt))}{" "}
                        {scan.scheduled && <span className="badge badge--muted history__auto">자동</span>}
                      </td>
                      <td>{scan.score !== null ? `${scan.score}점` : SCAN_STATUS_LABEL[scan.status]}</td>
                      <td>
                        <Link
                          href={scanPath(scan.id, null, history.name)}
                          aria-label={`${dateFormat.format(new Date(scan.createdAt))} 점검 결과 보기`}
                        >
                          결과 보기
                        </Link>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {history.scans.length >= 100 && <p className="field__hint">최근 100건까지 보여 줘요.</p>}
          </section>
        )}
      </main>
    </>
  );
}
