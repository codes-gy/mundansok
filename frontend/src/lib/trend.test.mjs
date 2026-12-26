import assert from "node:assert/strict";
import { test } from "node:test";
import { changeText, nearestPoint, scoreTrend } from "./trend.ts";

const scan = (id, createdAt, score, status = "DONE") => ({ id, createdAt, score, status, finishedAt: null });

test("최근 것부터 온 이력을 오래된 순으로 바꾸고 시간 간격대로 놓는다", () => {
  const points = scoreTrend([
    scan(3, "2026-12-11T00:00:00Z", 87),
    scan(2, "2026-12-08T12:00:00Z", 60),
    scan(1, "2026-12-01T00:00:00Z", 40),
  ]);
  assert.deepEqual(points.map((p) => [p.id, p.score, p.x]), [[1, 40, 0], [2, 60, 0.75], [3, 87, 1]]);
});

test("점수가 없는 점검(실패, 진행 중)은 그래프에서 뺀다", () => {
  const points = scoreTrend([
    scan(3, "2026-12-03T00:00:00Z", null, "RUNNING"),
    scan(2, "2026-12-02T00:00:00Z", null, "FAILED"),
    scan(1, "2026-12-01T00:00:00Z", 0),
  ]);
  assert.deepEqual(points.map((p) => p.id), [1]);
});

test("점이 하나이거나 시각이 모두 같으면 가운데에 둔다", () => {
  assert.equal(scoreTrend([scan(1, "2026-12-01T00:00:00Z", 50)])[0].x, 0.5);
  assert.deepEqual(scoreTrend([]), []);
});

test("가리킨 자리에서 가장 가까운 점을 고른다", () => {
  const points = scoreTrend([
    scan(3, "2026-12-11T00:00:00Z", 87),
    scan(2, "2026-12-08T12:00:00Z", 60),
    scan(1, "2026-12-01T00:00:00Z", 40),
  ]);
  assert.equal(nearestPoint(points, 0.1), 0);
  assert.equal(nearestPoint(points, 0.8), 1);
  assert.equal(nearestPoint(points, 5), 2);
});

test("지난 점검보다 얼마나 바뀌었는지 말로 보여 준다", () => {
  assert.equal(changeText(87, 40), "지난 점검보다 47점 올랐어요");
  assert.equal(changeText(40, 87), "지난 점검보다 47점 내렸어요");
  assert.equal(changeText(40, 40), "지난 점검과 같아요");
  assert.equal(changeText(40, undefined), "첫 점검이에요");
});
