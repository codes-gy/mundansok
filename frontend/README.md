# 문단속 프론트엔드

Next.js 16 (App Router). 화면은 로그인 → 도메인 입력 → 소유 인증 → 점검 진행 → 결과 리포트 순서다.

| 경로 | 화면 | 부르는 API |
|---|---|---|
| `/` | 랜딩 · 도메인 입력 | `POST /api/domains` (인증된 도메인이면 `POST /api/domains/{id}/scans`까지) |
| `/verify?domain=` | 소유 인증 (TXT 레코드 안내) | `POST /api/domains` · `POST /api/domains/{id}/verify` · `POST /api/domains/{id}/scans` |
| `/scans/{id}?domain=[#t=<토큰>]` | 점검 진행 · 결과 | `GET /api/scans/{id}` (+ 공유 링크면 `X-Scan-Token` 헤더, 끝날 때까지 2초마다) · 다시 점검 `POST /api/domains/{id}/scans` |
| `/login?next=` · `/signup?next=` | 로그인 · 가입 (끝나면 `next`의 같은 사이트 경로, 없으면 `/domains`) | `POST /api/auth/login` · `POST /api/auth/signup` |
| `/reset-password[#token=]` | 재설정 링크 요청 · 새 비밀번호 | `POST /api/auth/password-reset/request` · `/confirm` |
| `/domains` | 내 도메인 · 인증 상태 · 최근 점검 | `GET /api/domains` |
| `/domains`의 매주 자동 점검 | 자동 점검과 메일 알림 켜고 끄기 | `PUT /api/domains/{id}/weekly-scan` |
| `/domains/{id}` | 점검 이력, 점수 추이 그래프 | `GET /api/domains/{id}/scans` |
| `/unsubscribe#token=` | 알림 메일의 수신 거부(로그인 없이) | `POST /api/scan-alerts/unsubscribe` |
| 머리글 | 로그인 상태 · 로그아웃 | `GET /api/auth/me` · `POST /api/auth/logout` |

로그인은 백엔드 세션 쿠키로 한다. `GET` 외 요청에는 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 붙이고, 쿠키가 없으면 먼저 `GET /api/auth/csrf`를 부른다(`src/lib/api.ts`). 401이 오면 로그인 화면으로 보냈다가 원래 화면으로 돌아온다(돌아갈 주소는 `src/lib/nav.ts`의 `safeNext`가 같은 사이트 경로만 남긴다) ([ADR 0005](../docs/adr/0005-session-auth-with-bcrypt.md)).

가입하면 로그인되지 않고 확인 메일이 간다. 메일 링크는 `/verify-email#token=...`, 확인 전에는 내 도메인 화면이 "확인 메일 다시 받기"를 보여 준다. 탈퇴는 `/account` ([ADR 0007](../docs/adr/0007-account-mail-and-email-verification.md) · [0008](../docs/adr/0008-member-withdrawal-data-policy.md)).

테스트: `npm test`(Node 24 `node --test`, 타입 제거 기본 기능으로 `.ts`를 바로 불러온다).

결과는 그 도메인을 소유 인증한 회원이면 토큰 없이 볼 수 있다. 점검 요청 응답에서 한 번 받는 조회 토큰은 공유 링크용으로, 화면은 이를 주소의 `#` 뒤(fragment)에 실어 서버 로그 · `Referer`에 남지 않게 하고, 읽어서 헤더로 보낸다. 둘 다 아니면 404다 ([ADR 0001](../docs/adr/0001-scan-result-access-token.md) · [ADR 0006](../docs/adr/0006-per-member-domain-ownership.md)).

브라우저는 같은 출처의 `/api/*`를 부르고, `next.config.ts`의 rewrites가 `API_BASE_URL`로 넘긴다. 그래서 백엔드에 CORS 설정이 필요 없다.

## 실행

```bash
npm install
API_BASE_URL=http://localhost:8080 npm run dev   # 백엔드 ./gradlew bootRun 과 함께
npm run lint
npm run build
```

`API_BASE_URL`을 비우면 `http://localhost:8080`을 쓴다. 배포 환경에서는 백엔드 주소를 넣는다.
