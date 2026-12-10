# 인증된 도메인은 이름만 알면 누구나 점검을 요청하고 결과를 볼 수 있었다

## 문제(왜 중요했나)

- 문단속의 첫 원칙은 "내 도메인만"이다. 그런데 소유 인증이 사람이 아니라 **도메인 행**에 붙어 있어서, 누군가 한 번 인증한 도메인은 이름을 아는 누구나 새 점검을 요청할 수 있었다.
- 요청한 사람은 조회 토큰을 받아 **그 점검 결과**(노출된 `.env` · `.git` 경로, 빠진 보안 헤더 등)를 볼 수 있었다. 공격자에게 정찰 결과를 정리해 주는 셈이다(SECURITY.md 알려진 한계에 적혀 있던 항목).
- 인증 값도 도메인마다 하나라, 같은 도메인을 다시 등록하면 같은 값을 돌려줬다(`같은_도메인을_다시_등록하면_같은_토큰을_준다` 테스트). TXT 레코드는 공개 DNS라 값 자체도 누구나 조회할 수 있다.

## 분석

- 원인
  - `src/main/java/dev/codesgy/mundansok/scan/ScanService.java:66-69`(2차 PR 기준) — `request(domainId)`가 `domains.requireVerified(domain)`으로 **도메인의** 인증만 보고, 요청한 사람은 보지 않는다. 사용자를 식별할 수단(로그인)이 없었다.
  - `src/main/java/dev/codesgy/mundansok/domain/DomainService.java:38-47`(2차 PR 기준) — 같은 이름이면 기존 도메인과 토큰을 그대로 돌려준다.
  - `ScanService.get`은 요청 때 준 토큰만 맞으면 결과를 준다. 토큰은 요청한 누구에게나 발급된다.
- 재현: 2차 PR 코드의 `ScanFlowTest`는 로그인 없이 `POST /api/domains/{id}/scans` → 202, 받은 토큰으로 `GET /api/scans/{id}` → 200을 확인하는 테스트였다(요청자가 누구인지 묻지 않음).
- 대안 비교: 세션 · JWT, BCrypt · Argon2 → [ADR 0005](../adr/0005-session-auth-with-bcrypt.md) / 도메인 주인 한 명 · 회원별 도메인 행 · 도메인 × 회원 인증, 조회 토큰 유지 여부 → [ADR 0006](../adr/0006-per-member-domain-ownership.md)
- 선택: 이메일 + 비밀번호 회원(세션 쿠키 + CSRF), 회원별 인증 값(`domain_ownership`), 결과는 인증한 회원 또는 그 회원이 건넨 공유 링크만.

## 조치

- Spring Security 추가: `config/SecurityConfig`(세션 · SPA CSRF · 401/403 Problem Details · 로그아웃), `api/AuthController` · `api/LoginSessions`, `member/*`(회원 · 비밀번호 정책 · 로그인 시도 제한 · 재설정 토큰 · 개발용 메일).
- `domain/DomainOwnership` · `DomainService`(등록 · 인증 · 만료 확인을 회원 기준으로), `ScanService.request(domainId, memberId)` · `ScanService.get(scanId, memberId, token)`, `GET /api/domains`(내 도메인 목록).
- Flyway `V3__member.sql`: `member` · `domain_ownership` · `password_reset_token` 추가, `scan.requested_by` 추가, 예전 조회 토큰 무효화, `domain.verified_at` · `verification_token` 삭제.
- 화면: 로그인 · 가입 · 비밀번호 재설정 · 내 도메인 화면, 머리글 로그인 상태, 401이면 로그인 화면으로 보냈다가 돌아오기, 모든 POST에 CSRF 헤더.
- PR: `improve/phase3` 브랜치 PR

## 결과

| 지표 | 수정 전 (2차 PR 코드) | 수정 후 |
|---|---|---|
| 로그인 없이 인증된 도메인 점검 요청 | 202 | `401 UNAUTHENTICATED` (`AuthFlowTest`) |
| 같은 도메인을 다른 사람이 등록했을 때 인증 값 | 같은 값 | 회원마다 다른 값 (`DomainOwnershipTest`) |
| 주인이 넣은 TXT만 있을 때 다른 회원의 인증 | (회원 개념 없음 — 도메인이 이미 인증 상태) | `409 VERIFICATION_RECORD_NOT_FOUND`, 점검 요청 `403 DOMAIN_NOT_VERIFIED` |
| 등록 안 한 회원이 남의 도메인 id로 점검 요청 | (회원 개념 없음 — 202) | `404 DOMAIN_NOT_FOUND` |
| 인증 안 한 회원 · 상관없는 회원 · 비로그인이 결과 조회 | 토큰만 있으면 200(토큰은 누구에게나 발급) | `404 SCAN_NOT_FOUND`, 공유 링크(토큰)만 200 |
| 백엔드 테스트 | 97개 통과 | 121개 통과 · 실패 0 (H2, PostgreSQL 17) |

측정 방법: `./gradlew test`(Docker `gradle:8.10-jdk21`, Gradle wrapper 9.8.2). 기본 H2 한 번, 로컬 Docker `postgres:17-alpine`(포트 25652)에 `DATABASE_URL`로 붙여 한 번. 수정 전 값은 2차 PR 브랜치의 테스트 코드 · 결과(97개)에서 가져왔다. 화면은 백엔드(포트 25650) + `next dev`(포트 25651)를 띄워 Next.js 프록시를 거친 curl로 CSRF 쿠키 → 가입 → 내 정보 → 도메인 등록 → CSRF 헤더 없는 요청 403 → 로그아웃 → 401 → 재설정 요청 202(로그에 개발용 링크)를 확인했다. 브라우저로 화면을 직접 눌러 보지는 않았다.
