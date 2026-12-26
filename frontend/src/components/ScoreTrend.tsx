"use client";

import { useState } from "react";
import { nearestPoint, type TrendPoint } from "@/lib/trend";

const TICKS = [100, 50, 0];

const dayFormat = new Intl.DateTimeFormat("ko-KR", { month: "short", day: "numeric" });
const dateFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short" });

/** 점수 추이. 가리키거나 좌우 화살표 키로 점검 하나의 점수와 시각을 본다. 같은 값은 아래 점검 기록 표에도 있다 */
export function ScoreTrend({ points }: { points: TrendPoint[] }) {
  const [active, setActive] = useState<number | null>(null);
  const last = points.length - 1;
  const shown = active ?? last;

  function onKeyDown(event: React.KeyboardEvent) {
    const step = event.key === "ArrowLeft" ? -1 : event.key === "ArrowRight" ? 1 : 0;
    if (step === 0) return;
    event.preventDefault();
    setActive(Math.min(last, Math.max(0, shown + step)));
  }

  return (
    <div className="trend">
      <p className="trend__readout" aria-live="polite">
        <strong>{points[shown].score}점</strong>
        <span className="muted">{dateFormat.format(new Date(points[shown].createdAt))}</span>
      </p>
      <div className="trend__frame">
        <div className="trend__scale" aria-hidden="true">
          {TICKS.map((tick) => (
            <span key={tick} style={{ top: `${100 - tick}%` }}>
              {tick}
            </span>
          ))}
        </div>
        <div
          className="trend__plot"
          role="group"
          tabIndex={0}
          aria-label={`점수 추이 그래프, 점검 ${points.length}번. 좌우 화살표 키로 하나씩 볼 수 있어요`}
          onKeyDown={onKeyDown}
          onPointerMove={(event) => {
            const box = event.currentTarget.getBoundingClientRect();
            setActive(nearestPoint(points, (event.clientX - box.left) / box.width));
          }}
          onPointerLeave={() => setActive(null)}
          onBlur={() => setActive(null)}
        >
          {TICKS.map((tick) => (
            <span key={tick} className="trend__grid" style={{ top: `${100 - tick}%` }} />
          ))}
          <span className="trend__cursor" style={{ left: `${points[shown].x * 100}%` }} hidden={active === null} />
          {/* 선은 칸 크기에 맞춰 늘이고, 굵기는 그대로 둔다 */}
          <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
            <polyline points={points.map((p) => `${p.x * 100},${100 - p.score}`).join(" ")} />
          </svg>
          {points.map((point, index) => (
            <span
              key={point.id}
              className={index === shown ? "trend__dot trend__dot--active" : "trend__dot"}
              style={{ left: `${point.x * 100}%`, top: `${100 - point.score}%` }}
            />
          ))}
        </div>
        <div className="trend__days" aria-hidden="true">
          <span>{dayFormat.format(new Date(points[0].createdAt))}</span>
          {last > 0 && <span>{dayFormat.format(new Date(points[last].createdAt))}</span>}
        </div>
      </div>
    </div>
  );
}
