# 07. API 명세

공통: JSON, 오류는 RFC 9457 Problem Details + `code`

## 인증 공통 (FR-12) → [ADR 0005](../adr/0005-session-auth-with-bcrypt.md) · [0007](../adr/0007-account-mail-and-email-verification.md) · [0008](../adr/0008-member-withdrawal-data-policy.md) · [0009](../adr/0009-redis-session-and-progressive-login-delay.md)
- 로그인 상태는 서버 세션 쿠키(기본 `JSESSIONID`, `redis` 프로필은 Spring Session의 `SESSION`. HttpOnly · SameSite=Lax). 화면은 같은 출처 `/api`를 부르므로 쿠키가 그대로 붙는다
- 도메인 API(`/api/domains/**`)는 로그인 + **이메일 확인**이 필요하다. 확인 전이면 403 `EMAIL_NOT_VERIFIED`
- `GET` 외 요청은 CSRF 토큰 필요: 응답의 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 보낸다. 없거나 틀리면 403 `CSRF_INVALID`. 쿠키가 없으면 `GET /api/auth/csrf`로 받는다
- 아래 "로그인 필요" API를 로그인 없이 부르면 401 `UNAUTHENTICATED`
- 로그인 없이 쓸 수 있는 API: `/api/auth/signup` · `login` · `me` · `csrf` · `password-reset/*` · `email-verification/confirm`, `GET /api/scans/{id}`(공유 링크), `/actuator/health` · `/actuator/prometheus`
- 알림 메일 수신 거부 `POST /api/scan-alerts/unsubscribe`도 로그인 없이 쓴다(CSRF 토큰은 필요)

## POST /api/auth/signup — 회원가입
```json
// 요청
{ "email": "dev@example.com", "password": "correct-horse-42" }
// 202 Accepted — 이미 가입한 이메일이어도 똑같다. 로그인되지 않는다
{ "status": "VERIFICATION_SENT" }
```
- 새 이메일이면 회원을 만들고 `<화면 주소>/verify-email#token=<256비트 토큰>` 확인 메일(24시간, 1회용)을 보낸다. 이미 가입한 이메일이면 그 주소로 "이미 가입돼 있어요(로그인 · 재설정 링크)" 메일을 보낸다
- 같은 이메일로 가는 확인 · 안내 메일은 1시간 3통까지(넘으면 조용히 안 보냄). 같은 IP의 가입 요청은 1시간 10번, 넘으면 429 `SIGNUP_TOO_MANY_REQUESTS` + `Retry-After`
- 이메일은 앞뒤 공백 제거 · 소문자로 저장. 형식이 틀리면 400 `INVALID_EMAIL`
- 비밀번호: 10~64자, UTF-8 72바이트 이하, 이메일(앞부분)과 다름, 한 글자 반복 · 흔한 비밀번호 아님. 어기면 400 `WEAK_PASSWORD`
- (3차까지 있던 409 `EMAIL_TAKEN`은 없앴다 — 가입 여부를 알려 주지 않는다)

## POST /api/auth/login — 로그인
- 요청은 가입과 같다. 200 `{ "id", "email", "emailVerified" }`, 세션 id를 새로 발급한다. 이메일 확인 전에도 로그인은 된다
- 401 `INVALID_CREDENTIALS` — 이메일이 없어도 비밀번호가 틀려도 같은 응답
- 429 `LOGIN_TOO_MANY_ATTEMPTS` + `Retry-After`(초) — 점진적 지연. (이메일, IP) 쌍 5번 · 이메일 전체 20번 · IP 전체 30번까지는 바로, 그 뒤로는 5초부터 두 배씩(최대 15분) 기다려야 다음 시도를 받는다. 기다리는 동안은 맞는 비밀번호도 보지 않는다

## POST /api/auth/email-verification/confirm — 이메일 확인
- 요청 `{ "token": "..." }` → 204. 로그인하지 않아도 된다
- 400 `INVALID_VERIFICATION_TOKEN`(없음 · 만료 · 이미 사용)

## POST /api/auth/email-verification/resend — 확인 메일 다시 받기 (로그인 필요)
- 202. 이미 확인했으면 아무것도 하지 않는다. 같은 이메일 1시간 3통까지

## DELETE /api/auth/me — 탈퇴 (로그인 필요)
- 요청 `{ "password": "..." }` → 204. 회원 · 소유 인증 · 토큰 삭제, 그 회원이 요청한 점검의 요청자 · 공유 링크 제거, 모든 세션 만료 → [ADR 0008](../adr/0008-member-withdrawal-data-policy.md)
- 401 `INVALID_CREDENTIALS`(비밀번호 틀림) · 429 `LOGIN_TOO_MANY_ATTEMPTS`

## POST /api/auth/logout — 로그아웃
- 204. 세션을 끝낸다

## GET /api/auth/me — 로그인한 회원
- 200 `{ "id", "email", "emailVerified" }` · 401 `UNAUTHENTICATED`. `XSRF-TOKEN` 쿠키도 함께 준다

## GET /api/auth/csrf — CSRF 쿠키 받기
- 204, `XSRF-TOKEN` 쿠키

## POST /api/auth/password-reset/request — 재설정 링크 요청
- 요청 `{ "email": "..." }` → 항상 202(가입 여부를 알려 주지 않음). 가입한 이메일이면 `<화면 주소>/reset-password#token=<256비트 토큰>` 링크를 보낸다(30분 유효, 같은 이메일 1시간 3번까지)
- 메일은 `MAIL_ENABLED=true`면 SMTP로, 아니면 보내지 않고 로그만 남긴다(`MAIL_LOG_LINKS=true`면 링크 원문까지 — 개발용). 커밋 뒤 별도 스레드로 보낸다

## POST /api/auth/password-reset/confirm — 새 비밀번호 저장
- 요청 `{ "token": "...", "password": "..." }` → 204. 그 회원의 기존 세션을 모두 끊는다. 메일 링크를 썼으니 이메일 확인도 끝난 것으로 본다
- 400 `INVALID_RESET_TOKEN`(없음 · 만료 · 이미 사용) · 400 `WEAK_PASSWORD`

## GET /api/domains — 내 도메인 목록 (로그인 필요)
- 200: 아래 도메인 응답의 배열(등록한 순서). 각 항목에 `lastScan: { "id", "status", "score", "createdAt" } | null`
- `lastScan`은 소유 인증이 유효한 회원(`verified: true`)에게만 채운다. 인증 전이거나 유효 기간이 지났으면 점검이 있어도 `null`이다. 목록은 TXT 레코드를 다시 조회하지 않는다. 만료된 회원이 점검 이력이나 결과를 열면 그때 다시 확인하고, 레코드가 있으면 인증이 갱신돼 목록에도 다시 나온다

## POST /api/domains — 도메인 등록 (로그인 필요)
```json
// 요청
{ "name": "https://Shop.Example.com/" }
// 201 Created
{
  "id": 1, "name": "shop.example.com", "verified": false, "verifiedAt": null,
  "verification": { "type": "TXT", "name": "_mundansok-verify.shop.example.com", "value": "mundansok-verify=3f9c…" },
  "weeklyScan": false, "nextAutoScanAt": null
}
```
- 인증 값은 **회원마다 다르다**. 같은 회원이 다시 등록하면 같은 값, 다른 회원이 같은 도메인을 등록하면 같은 `id`에 다른 값 → [ADR 0006](../adr/0006-per-member-domain-ownership.md)
- 응답의 `verified` · `verifiedAt` · `verification`은 로그인한 회원 기준. `lastScan`은 목록에서만 채우고 여기서는 `null`
- `verified`는 인증 유효 기간(`mundansok.domain.verification-ttl`, 기본 24시간)까지 따진 값이다. 기간이 지나면 `verified: false`와 `verification` 안내를 다시 준다(`verifiedAt`은 마지막 인증 시각) → [ADR 0003](../adr/0003-domain-verification-ttl.md)
- 같은 이름을 동시에 등록해도 모두 같은 도메인(같은 id)을 받고, 같은 회원이면 같은 값을 받는다

## POST /api/domains/{id}/verify — 소유 인증 (로그인 필요)
- TXT 레코드에 **이 회원의** 값이 있어야 한다. 다른 회원이 넣은 값으로는 인증되지 않는다
- 200: `verified: true`, `verification: null`
- 404 `DOMAIN_NOT_FOUND`(이 회원이 등록하지 않은 도메인) · 409 `VERIFICATION_RECORD_NOT_FOUND` · 502 `DNS_UNAVAILABLE`

## POST /api/domains/{id}/scans — 점검 요청 (로그인 필요, 이 회원이 소유 인증한 도메인)
- 202: `{ "id": 7, "status": "QUEUED", ..., "accessToken": "Zm9v…(43자)" }`
- `accessToken`은 공유 링크용 결과 조회 토큰(256비트 난수, base64url). **이 응답에서 한 번만** 주고 서버에는 SHA-256 해시만 남는다 → [ADR 0001](../adr/0001-scan-result-access-token.md) · [ADR 0006](../adr/0006-per-member-domain-ownership.md)
- 404 `DOMAIN_NOT_FOUND`(이 회원이 등록하지 않은 도메인) · 403 `DOMAIN_NOT_VERIFIED` · 403 `DOMAIN_VERIFICATION_EXPIRED` · 429 `SCAN_COOLDOWN` · 502 `DNS_UNAVAILABLE` · 503 `SCAN_QUEUE_FULL`
- 인증 유효 기간이 지났으면 이때 TXT 레코드를 다시 조회한다. 레코드가 있으면 인증 시각을 갱신하고 점검하고, 없으면 `DOMAIN_VERIFICATION_EXPIRED`, DNS 조회 실패면 `DNS_UNAVAILABLE`
- 쿨다운은 회원이 아니라 도메인 단위(여러 회원이 인증해도 10분에 한 번). 같은 도메인 요청은 도메인 행 잠금으로 한 번에 하나씩 처리한다. 동시에 여러 번 보내도 점검은 하나만 만들어지고 나머지는 `SCAN_COOLDOWN` → [ADR 0002](../adr/0002-serialize-scan-requests-with-domain-row-lock.md)

## GET /api/domains/{id}/scans: 점검 이력 (로그인 필요, 이 회원이 소유 인증한 도메인)
```json
{
  "domainId": 1, "name": "shop.example.com",
  "scans": [
    { "id": 9, "status": "DONE", "score": 87, "scheduled": true, "createdAt": "2026-12-08T01:00:00Z", "finishedAt": "2026-12-08T01:00:09Z" },
    { "id": 7, "status": "FAILED", "score": null, "scheduled": false, "createdAt": "2026-12-01T01:00:00Z", "finishedAt": "2026-12-01T01:00:02Z" }
  ]
}
```
- `scheduled`가 `true`면 매주 자동 점검이다
- 최근 점검부터 100건까지. 누가 요청했는지는 담지 않는다(같은 도메인을 인증한 다른 회원의 점검도 함께 보인다)
- 권한과 오류는 점검 요청과 같다: 404 `DOMAIN_NOT_FOUND`, 403 `DOMAIN_NOT_VERIFIED`, 403 `DOMAIN_VERIFICATION_EXPIRED`, 502 `DNS_UNAVAILABLE`

## PUT /api/domains/{id}/weekly-scan: 매주 자동 점검과 메일 알림 (로그인 필요)
- 요청 `{ "enabled": true }`, 200: 도메인 응답(`lastScan`은 `null`). 기본은 꺼짐이고 회원마다 따로 켠다([ADR 0011](../adr/0011-weekly-scan-and-alert-mail.md))
- 켜면 곧 점검하고 그 뒤 7일마다 한다. 이미 예약이 있으면 앞당기지 않는다
- 켤 때의 권한과 오류는 점검 요청과 같다: 404 `DOMAIN_NOT_FOUND`, 403 `DOMAIN_NOT_VERIFIED`, 403 `DOMAIN_VERIFICATION_EXPIRED`, 502 `DNS_UNAVAILABLE`. 끌 때는 인증이 만료돼도 된다
- 도메인 응답에는 `weeklyScan`과 `nextAutoScanAt`(켜지 않았으면 `null`)이 있다

## POST /api/scan-alerts/unsubscribe: 알림 메일 수신 거부
- 요청 `{ "token": "..." }`, 200 `{ "domain": "shop.example.com" }`. 로그인하지 않아도 된다. 메일의 `<화면 주소>/unsubscribe#token=...`에서 버튼을 눌러야 부른다
- 메일을 받은 회원의 그 도메인만 끈다. 여러 번 불러도 같다
- 400 `INVALID_UNSUBSCRIBE_TOKEN`(없는 토큰)

## GET /api/scans/{id} — 점검 결과
- 볼 수 있는 경우: (1) 로그인한 회원이 그 도메인을 소유 인증했다 — 토큰 필요 없음, 또는 (2) 요청 헤더 `X-Scan-Token: <accessToken>`(공유 링크)이 맞다
- 그 밖에는(비로그인 · 등록만 하고 인증 안 한 회원 · 상관없는 회원 · 틀린 토큰) 없는 점검과 같은 404 `SCAN_NOT_FOUND`
- 소유자의 인증 유효 기간이 지났으면 TXT를 다시 확인해 갱신하고, 없으면 403 `DOMAIN_VERIFICATION_EXPIRED`
- 회원 기능(V3 마이그레이션) 전에 받은 토큰은 열리지 않는다
- 응답의 `accessToken`은 항상 `null`
```json
{
  "id": 7, "domainId": 1, "status": "DONE", "score": 50,
  "createdAt": "2026-11-03T01:00:00Z", "finishedAt": "2026-11-03T01:00:09Z",
  "findings": [
    { "check": "exposed-files", "severity": "HIGH", "title": "환경 변수 파일(.env) 노출",
      "detail": "https://shop.example.com/.env 가 200으로 응답하고 내용이 실제 파일 형식과 일치합니다",
      "recommendation": ".env 파일을 웹 루트 밖으로 옮기고, 안에 있던 비밀번호 · API 키는 모두 교체해 주세요" }
  ]
}
```
- 연결 실패 · DNS 실패 · 오류로 확인하지 못한 점검도 빈 결과가 아니라 `severity: "INFO"`, 제목 `…확인하지 못함`(또는 `점검을 끝내지 못함`) 항목으로 남는다. 결과가 하나도 없는 점검만 "문제 없음"이다 → [ADR 0004](../adr/0004-unchecked-as-info-finding.md)
- 결과를 저장하다 실패하면 `status: "FAILED"`, `error: "점검 결과를 저장하지 못함 (…)"`

## 오류 코드
| code | 상태 | 의미 |
|---|---|---|
| INVALID_DOMAIN | 400 | 형식 오류 · IP · 내부용 도메인 |
| INVALID_REQUEST | 400 | 필수 값 누락 |
| INVALID_EMAIL | 400 | 이메일 형식 오류 |
| WEAK_PASSWORD | 400 | 비밀번호 정책 위반 |
| INVALID_RESET_TOKEN | 400 | 재설정 토큰 없음 · 만료 · 이미 사용 |
| INVALID_VERIFICATION_TOKEN | 400 | 이메일 확인 토큰 없음 · 만료 · 이미 사용 |
| INVALID_UNSUBSCRIBE_TOKEN | 400 | 수신 거부 토큰이 맞지 않음 |
| UNAUTHENTICATED | 401 | 로그인 필요 (세션 없음 · 만료 · 비밀번호 재설정으로 끊김) |
| INVALID_CREDENTIALS | 401 | 이메일 또는 비밀번호가 맞지 않음 |
| CSRF_INVALID | 403 | CSRF 토큰 없음 · 틀림 |
| EMAIL_NOT_VERIFIED | 403 | 이메일 확인 전 도메인 API 호출 |
| LOGIN_TOO_MANY_ATTEMPTS | 429 | 로그인 실패가 쌓여 잠시 기다려야 함(`Retry-After`) |
| SIGNUP_TOO_MANY_REQUESTS | 429 | 같은 IP 가입 요청이 많음(`Retry-After`) |
| DOMAIN_NOT_FOUND / SCAN_NOT_FOUND | 404 | 없는 리소스, 또는 볼 권한이 없음 (내가 등록하지 않은 도메인, 소유 인증도 맞는 토큰도 없는 점검) |
| DOMAIN_NOT_VERIFIED | 403 | 소유 인증 전 점검 요청 |
| DOMAIN_VERIFICATION_EXPIRED | 403 | 인증 유효 기간이 지났고 TXT 레코드도 없음 — 레코드를 다시 넣고 인증 |
| VERIFICATION_RECORD_NOT_FOUND | 409 | TXT 레코드에 인증 값 없음 |
| SCAN_COOLDOWN | 429 | 10분 안 재점검 |
| SCAN_QUEUE_FULL | 503 | 점검 풀이 가득 참 — 기록을 남기지 않으니 잠시 후 바로 다시 요청 가능 |
| DNS_UNAVAILABLE | 502 | DNS 조회 실패 |
| CONFLICT | 409 | 동시 요청이 DB 제약에 걸림 — 잠시 후 다시 시도 (정상 흐름에서는 나오지 않도록 처리해 둔 안전망) |
