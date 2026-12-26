// 점검 이력을 점수 그래프로 옮기는 계산. 브라우저 API에 기대지 않아 node --test로 바로 시험한다 (src/lib/trend.test.mjs)
import type { HistoryItem } from "./api";

/** x는 첫 점검 0, 마지막 점검 1 사이의 자리(실제 시간 간격대로) */
export type TrendPoint = { id: number; score: number; createdAt: string; x: number };

/** 끝난 점검만 오래된 순으로 */
export function scoreTrend(scans: HistoryItem[]): TrendPoint[] {
  const done = scans.flatMap((scan) => (scan.score === null ? [] : [{ ...scan, score: scan.score }])).reverse();
  if (done.length === 0) return [];
  const start = Date.parse(done[0].createdAt);
  const span = Date.parse(done[done.length - 1].createdAt) - start;
  return done.map(({ id, score, createdAt }) => ({
    id,
    score,
    createdAt,
    x: span > 0 ? (Date.parse(createdAt) - start) / span : 0.5,
  }));
}

export function nearestPoint(points: TrendPoint[], x: number) {
  let nearest = 0;
  points.forEach((point, index) => {
    if (Math.abs(point.x - x) < Math.abs(points[nearest].x - x)) nearest = index;
  });
  return nearest;
}

export function changeText(score: number, previous: number | undefined) {
  if (previous === undefined) return "첫 점검이에요";
  if (score === previous) return "지난 점검과 같아요";
  return `지난 점검보다 ${Math.abs(score - previous)}점 ${score > previous ? "올랐어요" : "내렸어요"}`;
}
