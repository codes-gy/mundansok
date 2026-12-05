// node --test (npm test). 타입 제거는 Node 24 기본 기능이라 nav.ts를 그대로 불러온다
import assert from "node:assert/strict";
import { test } from "node:test";
import { safeNext } from "./nav.ts";

const ORIGIN = "https://mundansok.example";

test("같은 사이트 경로는 그대로 쓴다", () => {
  assert.equal(safeNext("/domains"), "/domains");
  assert.equal(safeNext("/verify?domain=example.com"), "/verify?domain=example.com");
  assert.equal(safeNext("/scans/1?domain=a.com#t=abc"), "/scans/1?domain=a.com#t=abc");
});

test("값이 없거나 다른 사이트 주소면 내 도메인으로 보낸다", () => {
  for (const next of [null, "", "https://evil.example", "//evil.example", "/\\evil.example", "evil.example"]) {
    assert.equal(safeNext(next), "/domains", JSON.stringify(next));
  }
});

// 브라우저 URL 파서는 탭 · 줄바꿈을 지운다: "/\t/evil.example"은 "//evil.example"이 되어 다른 사이트로 간다.
// Next.js router.push는 출처가 다르면 그 주소로 전체 페이지 이동을 한다 (4차 리뷰)
test("탭 · 줄바꿈 · 역슬래시를 끼워 넣어도 다른 사이트로 보내지 않는다", () => {
  for (const next of ["/\t/evil.example", "/\n/evil.example", "/\r/evil.example", "\t//evil.example", "/\\/evil.example", "/\t\\evil.example"]) {
    const result = safeNext(next);
    assert.equal(new URL(result, ORIGIN).origin, ORIGIN, JSON.stringify(next) + " -> " + JSON.stringify(result));
  }
});
