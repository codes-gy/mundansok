# 07. API 명세

공통: JSON, 오류는 RFC 9457 Problem Details + `code`

## POST /api/domains — 도메인 등록
```json
// 요청
{ "name": "https://Shop.Example.com/" }
// 201 Created
{
  "id": 1, "name": "shop.example.com", "verified": false, "verifiedAt": null,
  "verification": { "type": "TXT", "name": "_mundansok-verify.shop.example.com", "value": "mundansok-verify=3f9c…" }
}
```
- `verified`는 인증 유효 기간(`mundansok.domain.verification-ttl`, 기본 24시간)까지 따진 값이다. 기간이 지나면 `verified: false`와 `verification` 안내를 다시 준다(`verifiedAt`은 마지막 인증 시각) → [ADR 0003](../adr/0003-domain-verification-ttl.md)
- 같은 이름을 동시에 등록해도 모두 같은 도메인(같은 id · 값)을 받는다

## POST /api/domains/{id}/verify — 소유 인증
- 200: `verified: true`, `verification: null`
- 409 `VERIFICATION_RECORD_NOT_FOUND` · 502 `DNS_UNAVAILABLE`

## POST /api/domains/{id}/scans — 점검 요청
- 202: `{ "id": 7, "status": "QUEUED", ..., "accessToken": "Zm9v…(43자)" }`
- `accessToken`은 결과 조회 토큰(256비트 난수, base64url). **이 응답에서 한 번만** 주고 서버에는 SHA-256 해시만 남는다 → [ADR 0001](../adr/0001-scan-result-access-token.md)
- 403 `DOMAIN_NOT_VERIFIED` · 403 `DOMAIN_VERIFICATION_EXPIRED` · 429 `SCAN_COOLDOWN` · 502 `DNS_UNAVAILABLE` · 503 `SCAN_QUEUE_FULL`
- 인증 유효 기간이 지났으면 이때 TXT 레코드를 다시 조회한다. 레코드가 있으면 인증 시각을 갱신하고 점검하고, 없으면 `DOMAIN_VERIFICATION_EXPIRED`, DNS 조회 실패면 `DNS_UNAVAILABLE`
- 같은 도메인 요청은 도메인 행 잠금으로 한 번에 하나씩 처리한다. 동시에 여러 번 보내도 점검은 하나만 만들어지고 나머지는 `SCAN_COOLDOWN` → [ADR 0002](../adr/0002-serialize-scan-requests-with-domain-row-lock.md)

## GET /api/scans/{id} — 점검 결과
- 요청 헤더 `X-Scan-Token: <accessToken>` 필수. 없거나 틀리면 없는 점검과 같은 404 `SCAN_NOT_FOUND`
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
| DOMAIN_NOT_FOUND / SCAN_NOT_FOUND | 404 | 없는 리소스 (점검은 조회 토큰이 없거나 틀린 경우도 포함) |
| DOMAIN_NOT_VERIFIED | 403 | 소유 인증 전 점검 요청 |
| DOMAIN_VERIFICATION_EXPIRED | 403 | 인증 유효 기간이 지났고 TXT 레코드도 없음 — 레코드를 다시 넣고 인증 |
| VERIFICATION_RECORD_NOT_FOUND | 409 | TXT 레코드에 인증 값 없음 |
| SCAN_COOLDOWN | 429 | 10분 안 재점검 |
| SCAN_QUEUE_FULL | 503 | 점검 풀이 가득 참 — 기록을 남기지 않으니 잠시 후 바로 다시 요청 가능 |
| DNS_UNAVAILABLE | 502 | DNS 조회 실패 |
| CONFLICT | 409 | 동시 요청이 DB 제약에 걸림 — 잠시 후 다시 시도 (정상 흐름에서는 나오지 않도록 처리해 둔 안전망) |
