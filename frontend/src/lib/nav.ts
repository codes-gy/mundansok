// 화면 안 이동 주소 다루기. 브라우저 API에 기대지 않아 node --test로 바로 시험한다 (src/lib/nav.test.mjs)

const FALLBACK = "/domains";
/** 출처 비교용 가짜 기준 주소. 실제로 접속하지 않는다 */
const BASE = "https://same-site.invalid";

/**
 * 로그인 뒤 돌아갈 곳(next)은 같은 사이트 경로만 받는다 — 다른 사이트로 넘기는 열린 리다이렉트 방지.
 * 글자로만 "//" 를 막으면 "/\t/evil.example" 처럼 브라우저 URL 파서가 지우는 탭 · 줄바꿈을 끼운 값이 빠져나간다.
 * 그래서 브라우저와 같은 규칙(WHATWG URL)으로 풀어 출처가 그대로인지 보고, 푼 결과(경로 + 쿼리 + #)만 돌려준다
 */
export function safeNext(next: string | null) {
  if (!next || !next.startsWith("/")) return FALLBACK;
  let url: URL;
  try {
    url = new URL(next, BASE);
  } catch {
    return FALLBACK;
  }
  if (url.origin !== BASE) return FALLBACK;
  return url.pathname + url.search + url.hash;
}
