# 문단속 프론트엔드

Next.js 16 (App Router). 화면은 도메인 입력 → 소유 인증 → 점검 진행 → 결과 리포트 순서다.

| 경로 | 화면 | 부르는 API |
|---|---|---|
| `/` | 랜딩 · 도메인 입력 | `POST /api/domains` (인증된 도메인이면 `POST /api/domains/{id}/scans`까지) |
| `/verify?domain=` | 소유 인증 (TXT 레코드 안내) | `POST /api/domains` · `POST /api/domains/{id}/verify` · `POST /api/domains/{id}/scans` |
| `/scans/{id}?domain=#t=<토큰>` | 점검 진행 · 결과 | `GET /api/scans/{id}` + `X-Scan-Token` 헤더 (끝날 때까지 2초마다) · 다시 점검 `POST /api/domains/{id}/scans` |

결과 조회 토큰은 점검 요청 응답에서 한 번만 받는다. 화면은 이를 주소의 `#` 뒤(fragment)에 실어 서버 로그 · `Referer`에 남지 않게 하고, 읽어서 헤더로 보낸다. 토큰이 없거나 틀리면 404다 ([ADR 0001](../docs/adr/0001-scan-result-access-token.md)).

브라우저는 같은 출처의 `/api/*`를 부르고, `next.config.ts`의 rewrites가 `API_BASE_URL`로 넘긴다. 그래서 백엔드에 CORS 설정이 필요 없다.

## 실행

```bash
npm install
API_BASE_URL=http://localhost:8080 npm run dev   # 백엔드 ./gradlew bootRun 과 함께
npm run lint
npm run build
```

`API_BASE_URL`을 비우면 `http://localhost:8080`을 쓴다. 배포 환경에서는 백엔드 주소를 넣는다.
