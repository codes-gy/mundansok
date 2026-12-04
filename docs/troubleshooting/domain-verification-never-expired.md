# 소유 인증이 만료되지 않아, 주인이 바뀐 도메인도 계속 점검할 수 있었다

## 문제(왜 중요했나)

- 원칙은 "내 도메인만" 점검이다. 그런데 한 번 인증한 도메인은 `verified_at`이 영구히 남아, TXT 레코드를 지우거나 도메인 주인이 바뀌어도 누구나 계속 점검을 요청할 수 있었다. 화면은 오히려 "점검이 끝나면 지워도 돼요"라고 안내했다.

## 분석

- 원인
  - `src/main/java/dev/codesgy/mundansok/domain/DomainService.java:38` (수정 전) — `verify`가 `isVerified()`면 바로 돌려준다. `Domain.isVerified()`는 `verifiedAt != null`.
  - `ScanService.request` — 같은 `isVerified()`만 본다. TXT를 다시 확인하는 경로가 없다.
  - `frontend/src/components/VerifyView.tsx:87` (수정 전) — "점검이 끝나면 지워도 돼요".
- 재현: `verified_at`을 25시간 전으로 넣은 도메인(TXT 없음)에 `POST /api/domains/{id}/scans` → 수정 전 `202`.
- 대안 비교: 유효 기간 + 자동 재확인 · 매 요청 재확인 · 수동 재인증 · 7/30일 · 정기 작업 → [ADR 0003](../adr/0003-domain-verification-ttl.md)
- 선택: 유효 기간 24시간(`mundansok.domain.verification-ttl`), 지나면 점검 요청 때 TXT 재확인 후 갱신 또는 거절.

## 조치

- `DomainProperties`(`verification-ttl`, 기본 24h), `DomainService.isVerified(domain)` · `requireVerified(domain)` 추가. `Domain.isVerified()` 삭제.
- `ScanService.request`는 잠근 도메인으로 `requireVerified`를 부른다. 만료 + TXT 있음 → `verified_at` 갱신, 만료 + TXT 없음 → `403 DOMAIN_VERIFICATION_EXPIRED`, DNS 실패 → `502 DNS_UNAVAILABLE`.
- `DomainController` 응답의 `verified`가 유효 기간을 반영하고, 만료되면 TXT 안내를 다시 준다.
- 화면: 안내 문구 변경, 점검 요청이 `DOMAIN_VERIFICATION_EXPIRED`면 도메인을 다시 불러와 TXT 안내를 보여 준다.
- 테스트: `ScanFlowTest`에 4개 추가, `TestRows.verifiedDomain(jdbc, name, verifiedAt)` 추가.
- PR: `improve/phase2` 브랜치 PR, 커밋 "fix: 도메인 소유 인증에 유효 기간(24시간)을 두고 만료 뒤 TXT를 다시 확인"

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| 25시간 전 인증 · TXT 없음 → 점검 요청 | `202` (점검 실행) | `403 DOMAIN_VERIFICATION_EXPIRED`, 점검 0개 |
| 25시간 전 인증 · TXT 있음 → 점검 요청 | `202` | `202`, `verified_at` 갱신 |
| 25시간 전 인증 · DNS 실패 → 점검 요청 | `202` | `502 DNS_UNAVAILABLE`, 점검 0개 |
| 23시간 전 인증 · TXT 없음 → 점검 요청 | `202` | `202` (재확인 안 함) |
| 새 테스트 4개 | 3개 실패, 1개 통과(23시간 케이스는 기존 동작과 같음) | 4개 통과 |

측정 방법: 2026-12-05 로컬 `./gradlew test --tests '*ScanFlowTest'`(수정 전 · 후). 기존에 레코드를 지운 사용자가 다시 인증해야 하는 영향은 미측정.
