# 07. API 명세

공통: JSON, 오류는 RFC 9457 Problem Details + `code`

## 인증 공통 (FR-12) → [ADR 0005](../adr/0005-session-auth-with-bcrypt.md)
- 로그인 상태는 서버 세션 쿠키(`JSESSIONID`, HttpOnly · SameSite=Lax). 화면은 같은 출처 `/api`를 부르므로 쿠키가 그대로 붙는다
- `GET` 외 요청은 CSRF 토큰 필요: 응답의 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 보낸다. 없거나 틀리면 403 `CSRF_INVALID`. 쿠키가 없으면 `GET /api/auth/csrf`로 받는다
- 아래 "로그인 필요" API를 로그인 없이 부르면 401 `UNAUTHENTICATED`
- 로그인 없이 쓸 수 있는 API: `/api/auth/signup` · `login` · `me` · `csrf` · `password-reset/*`, `GET /api/scans/{id}`(공유 링크), `/actuator/health` · `/actuator/prometheus`

## POST /api/auth/signup — 회원가입
```json
// 요청
{ "email": "dev@example.com", "password": "correct-horse-42" }
// 201 Created (가입하면 바로 로그인된 세션)
{ "id": 1, "email": "dev@example.com" }
```
- 이메일은 앞뒤 공백 제거 · 소문자로 저장. 형식이 틀리면 400 `INVALID_EMAIL`
- 비밀번호: 10~64자, UTF-8 72바이트 이하, 이메일(앞부분)과 다름, 한 글자 반복 · 흔한 비밀번호 아님. 어기면 400 `WEAK_PASSWORD`
- 이미 가입한 이메일 409 `EMAIL_TAKEN`

## POST /api/auth/login — 로그인
- 요청은 가입과 같다. 200 `{ "id", "email" }`, 세션 id를 새로 발급한다
- 401 `INVALID_CREDENTIALS` — 이메일이 없어도 비밀번호가 틀려도 같은 응답
- 429 `LOGIN_TOO_MANY_ATTEMPTS` — 같은 이메일 15분 안 5번, 같은 IP 15분 안 30번 실패하면 15분 동안(맞는 비밀번호도) 거절

## POST /api/auth/logout — 로그아웃
- 204. 세션을 끝낸다

## GET /api/auth/me — 로그인한 회원
- 200 `{ "id", "email" }` · 401 `UNAUTHENTICATED`. `XSRF-TOKEN` 쿠키도 함께 준다

## GET /api/auth/csrf — CSRF 쿠키 받기
- 204, `XSRF-TOKEN` 쿠키

## POST /api/auth/password-reset/request — 재설정 링크 요청
- 요청 `{ "email": "..." }` → 항상 202(가입 여부를 알려 주지 않음). 가입한 이메일이면 `<화면 주소>/reset-password#token=<256비트 토큰>` 링크를 보낸다(30분 유효, 같은 이메일 1시간 3번까지)
- 메일 발송은 아직 없다. 개발 환경에서 `PASSWORD_RESET_LOG_LINK=true`면 서버 로그에 링크가 남는다

## POST /api/auth/password-reset/confirm — 새 비밀번호 저장
- 요청 `{ "token": "...", "password": "..." }` → 204. 그 회원의 기존 세션을 모두 끊는다
- 400 `INVALID_RESET_TOKEN`(없음 · 만료 · 이미 사용) · 400 `WEAK_PASSWORD`

## GET /api/domains — 내 도메인 목록 (로그인 필요)
- 200: 아래 도메인 응답의 배열(등록한 순서). 각 항목에 `lastScan: { "id", "status", "score", "createdAt" } | null`

## POST /api/domains — 도메인 등록 (로그인 필요)
```json
// 요청
{ "name": "https://Shop.Example.com/" }
// 201 Created
{
  "id": 1, "name": "shop.example.com", "verified": false, "verifiedAt": null,
  "verification": { "type": "TXT", "name": "_mundansok-verify.shop.example.com", "value": "mundansok-verify=3f9c…" }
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
| UNAUTHENTICATED | 401 | 로그인 필요 (세션 없음 · 만료 · 비밀번호 재설정으로 끊김) |
| INVALID_CREDENTIALS | 401 | 이메일 또는 비밀번호가 맞지 않음 |
| CSRF_INVALID | 403 | CSRF 토큰 없음 · 틀림 |
| EMAIL_TAKEN | 409 | 이미 가입한 이메일 |
| LOGIN_TOO_MANY_ATTEMPTS | 429 | 로그인 실패가 많아 잠시 막음 |
| DOMAIN_NOT_FOUND / SCAN_NOT_FOUND | 404 | 없는 리소스, 또는 볼 권한이 없음 (내가 등록하지 않은 도메인, 소유 인증도 맞는 토큰도 없는 점검) |
| DOMAIN_NOT_VERIFIED | 403 | 소유 인증 전 점검 요청 |
| DOMAIN_VERIFICATION_EXPIRED | 403 | 인증 유효 기간이 지났고 TXT 레코드도 없음 — 레코드를 다시 넣고 인증 |
| VERIFICATION_RECORD_NOT_FOUND | 409 | TXT 레코드에 인증 값 없음 |
| SCAN_COOLDOWN | 429 | 10분 안 재점검 |
| SCAN_QUEUE_FULL | 503 | 점검 풀이 가득 참 — 기록을 남기지 않으니 잠시 후 바로 다시 요청 가능 |
| DNS_UNAVAILABLE | 502 | DNS 조회 실패 |
| CONFLICT | 409 | 동시 요청이 DB 제약에 걸림 — 잠시 후 다시 시도 (정상 흐름에서는 나오지 않도록 처리해 둔 안전망) |
