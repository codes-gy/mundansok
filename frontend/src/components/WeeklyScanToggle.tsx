"use client";

import { useState } from "react";
import { ApiError, type DomainResponse, setWeeklyScan } from "@/lib/api";

const SOON_MS = 60 * 60 * 1000;
const dayFormat = new Intl.DateTimeFormat("ko-KR", { month: "long", day: "numeric" });

/** 매주 자동 점검과 메일 알림을 켜고 끈다. 기본은 꺼짐이고, 끄는 것은 인증이 만료돼도 된다 */
export function WeeklyScanToggle({ domain }: { domain: DomainResponse }) {
  const [state, setState] = useState({ enabled: domain.weeklyScan, nextAt: domain.nextAutoScanAt });
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // 처음 그릴 때의 시각으로 예약이 가까운지 본다 (그리는 동안 Date.now() 를 부르지 않는다)
  const [openedAt] = useState(() => Date.now());

  async function onChange(event: React.ChangeEvent<HTMLInputElement>) {
    setPending(true);
    setError(null);
    try {
      const result = await setWeeklyScan(domain.id, event.target.checked);
      setState({ enabled: result.weeklyScan, nextAt: result.nextAutoScanAt });
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "설정을 바꾸지 못했어요");
    } finally {
      setPending(false);
    }
  }

  const hintId = `weekly-${domain.id}`;
  return (
    <div className="weekly">
      <label className="weekly__label">
        <input
          type="checkbox"
          checked={state.enabled}
          onChange={onChange}
          disabled={pending || (!domain.verified && !state.enabled)}
          aria-describedby={hintId}
        />
        매주 자동 점검하고 메일로 알림 받기
      </label>
      <p id={hintId} className="field__hint">
        {state.enabled
          ? domain.verified || !domain.verifiedAt
            ? `${nextText(state.nextAt, openedAt)} TXT 레코드를 지우면 점검하지 않아요.`
            : "점검할 때 TXT 레코드를 다시 확인해요. 레코드가 없으면 점검하지 않아요."
          : domain.verified
            ? "새로 찾은 높음 항목이 있거나 인증서 만료가 14일 안으로 다가오면 가입한 이메일로 알려요."
            : "소유 인증을 마치면 켤 수 있어요."}
      </p>
      {error && (
        <p role="alert" className="field__error">
          {error}
        </p>
      )}
    </div>
  );
}

function nextText(nextAt: string | null, now: number) {
  // 켜면 예약이 "지금"으로 잡히는데, 그 시각은 화면을 연 때보다 늦다. 한 시간 안이면 곧 점검하는 것으로 본다
  if (!nextAt || Date.parse(nextAt) <= now + SOON_MS) return "곧 점검하고, 그 뒤로 매주 점검해요.";
  return `다음 자동 점검은 ${dayFormat.format(new Date(nextAt))}이에요.`;
}
