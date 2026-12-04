# 문단속 (Mundansok)

> 로그인한 회원이 소유를 인증한 도메인을 **공격 없이** 6가지 항목으로 점검해 점수와 고치는 방법을 알려 주는 외부 노출 점검 서비스 — 백엔드 자동 테스트 121개 통과(2026-12-05 로컬 `./gradlew test`, H2 · PostgreSQL 17 모두)

회사 도메인을 넣으면, 공격자가 밖에서 먼저 보게 될 약점을 찾아 쉬운 말로 알려 줍니다.
AI 도구로 공격 정찰이 자동화되면서, 노출된 설정 파일 · 만료된 인증서 · 빠진 보안 헤더 · 위조 가능한 메일 도메인이 빠르게 찾아집니다.
문단속은 같은 시선으로, **공격 없이** 내 도메인을 점검하고 무엇부터 고칠지 알려 줍니다.

<!-- TODO: 시연 GIF/스크린샷 추가 (도메인 입력 → TXT 인증 → 결과 리포트) -->

## 맡은 부분

<!-- TODO: 실제 담당 범위 확인 필요. 기획 문서(docs/planning/02-team-rnr.md)는 5인 팀 운영을 가정한 역할 분담이다 -->
기획(헌장 · 요구사항 · 아키텍처 · ERD · API 명세 · 위험 · 협업 규칙)부터 백엔드 · 프론트엔드 · 운영 지표까지 이 저장소에서 진행했습니다. 팀 프로젝트 방식(이슈 · PR · 리뷰)을 전제로 5인 팀 기준 산출물을 작성했습니다 → [docs/planning](docs/planning/README.md)

## 핵심 문제와 해결

| 문제 | 해결 | 결과 |
|---|---|---|
| 점검 결과 id가 순번이라, id만 바꿔 부르면 남의 도메인 약점 목록을 모을 수 있었다 | 점검 요청자에게만 256비트 조회 토큰을 주고 해시만 저장, 조회는 `X-Scan-Token` 헤더 필요 · 틀리면 404 ([ADR 0001](docs/adr/0001-scan-result-access-token.md)) | 토큰 없는 조회 200 → 404 ([문제 해결 기록](docs/troubleshooting/scan-result-enumeration.md)) |
| 점검 대상이 내부망 주소로 풀리면 서버가 내부망을 대신 찌르는 도구(SSRF)가 될 수 있다 | 요청 전 풀리는 모든 IP를 검사해 사설 · 루프백 · 링크 로컬 · CGNAT · ULA면 요청하지 않음, 리다이렉트 안 따라감 (`net/AddressGuard`) | `AddressGuardTest` · 점검별 테스트. DNS 리바인딩은 남은 한계([SECURITY.md](SECURITY.md)) |
| 메모리 스레드 풀이라 서버가 재시작되면 점검이 QUEUED · RUNNING으로 영원히 남는다 | 시작할 때 오래된 미완료 점검을 FAILED로 정리, 풀이 가득 차면 503으로 거절하고 기록을 지움 ([운영 · 관측성](#운영--관측성)) | `ScanRecoveryTest` · `ScanRejectionTest` |
| 같은 도메인에 동시에 점검을 요청하면 모두 10분 쿨다운을 통과해 대상에 점검이 여러 번 나갔다 | 점검 요청 트랜잭션에서 도메인 행을 `SELECT ... FOR UPDATE`로 잠가 한 줄로 세움 ([ADR 0002](docs/adr/0002-serialize-scan-requests-with-domain-row-lock.md)) | 16개 동시 요청에서 점검 6~10개 → 1개 ([문제 해결 기록](docs/troubleshooting/scan-cooldown-race.md)) |
| 한 번 소유 인증하면 영구히 유효해, TXT를 지우거나 주인이 바뀐 도메인도 계속 점검할 수 있었다 | 인증은 24시간 유효, 지나면 점검 요청 때 TXT를 다시 확인해 갱신 또는 거절 ([ADR 0003](docs/adr/0003-domain-verification-ttl.md)) | 만료 + TXT 없음 202 → 403 `DOMAIN_VERIFICATION_EXPIRED` ([문제 해결 기록](docs/troubleshooting/domain-verification-never-expired.md)) |
| HTTPS 연결에 실패한 점검이 결과가 비어 화면에 "문제 없음"으로 나왔다 | 연결 실패 시 INFO "…확인하지 못함" 항목을 남기고 화면이 따로 표시 ([ADR 0004](docs/adr/0004-unchecked-as-info-finding.md)) | 빈 결과 → "확인하지 못함" ([문제 해결 기록](docs/troubleshooting/unchecked-shown-as-passed.md)) |
| 인증된 도메인은 이름만 알면 누구나 점검을 요청하고 결과를 볼 수 있었다(인증이 사람이 아니라 도메인에 붙고, 인증 값도 도메인마다 하나) | 이메일 + 비밀번호 회원(BCrypt · 세션 쿠키 · CSRF · 로그인 시도 제한, [ADR 0005](docs/adr/0005-session-auth-with-bcrypt.md)), 회원별 소유 인증 값 · 인증한 회원과 공유 링크만 결과 조회([ADR 0006](docs/adr/0006-per-member-domain-ownership.md)) | 비로그인 점검 요청 202 → 401, 남의 TXT로 인증 불가, 권한 없는 결과 조회 404 ([문제 해결 기록](docs/troubleshooting/anyone-could-scan-verified-domain.md)) |
| 같은 도메인 동시 등록 시 유니크 위반으로 500 · 결과 저장 실패 시 점검이 RUNNING으로 남음 | 유니크 위반이면 기존 행을 다시 읽음 + 409 처리기 / 실행 중 예외면 바로 FAILED | 동시 등록 500 9건 → 0건 ([기록](docs/troubleshooting/domain-register-race-500.md)) · RUNNING → FAILED ([기록](docs/troubleshooting/scan-stuck-running-on-save-failure.md)) |

## 원칙
- **내 도메인만** — 로그인한 회원이 DNS TXT 레코드로 소유를 인증한 도메인만 점검합니다. 인증 값은 회원마다 다르고, 24시간 유효하며, 지나면 점검할 때 레코드를 다시 확인합니다
- **공격하지 않고 확인만** — 일반 GET · TLS 연결 · DNS 조회만 합니다
- **내부망 차단** — 사설 · 루프백 · 링크 로컬 주소로 풀리는 호스트는 요청하지 않습니다
- **비밀은 저장하지 않음** — 노출 여부와 근거 요약만 남깁니다
- **결과는 주인에게만** — 점검 결과는 그 도메인을 소유 인증한 회원, 또는 그 회원이 건넨 공유 링크로만 볼 수 있습니다

## 점검 항목
| 점검 | 내용 |
|---|---|
| TLS | 인증서 만료 · 호스트 이름 · TLS 버전 · CAA 레코드 |
| HTTPS 전환 | `http://` 접속이 `https://`로 넘어가는지 |
| 보안 헤더 | HSTS(유지 기간 포함) · CSP(인라인 스크립트 허용 포함) · nosniff · 클릭재킹 방지 · Referrer-Policy · 쿠키 Secure · HttpOnly · SameSite · 서버 버전 · X-Powered-By 노출 |
| 민감 파일 | `.git` · `.svn` · `.DS_Store` · `.env` · Actuator env · heapdump(목록만 확인) · server-status · phpinfo · OpenAPI 문서 (본문 서명으로 판정) |
| CORS | 아무 출처나 그대로 허용하는지, 로그인 정보(쿠키)까지 허용하는지 |
| 메일 위조 방지 | SPF · DMARC |

점수: 100점에서 높음 −20, 보통 −10, 낮음 −3 (최저 0).

## 기술 스택과 고른 이유
| 기술 | 고른 이유 |
|---|---|
| Java 21 · Spring Boot 4.1 · Spring Data JPA | REST API · 트랜잭션 · 비동기 실행 · 지표(actuator)를 한 프레임워크로 |
| Spring Security 7 · 세션 쿠키 + CSRF · BCrypt | 같은 출처 프록시 구조라 HttpOnly 세션 쿠키가 가장 단순하고, 비밀번호 재설정 때 기존 로그인을 서버에서 바로 끊을 수 있다 ([ADR 0005](docs/adr/0005-session-auth-with-bcrypt.md)) |
| Flyway · PostgreSQL | 스키마를 마이그레이션 파일(`db/migration`)로 관리하고, JPA는 `ddl-auto: validate`로 검증만 |
| H2 (PostgreSQL 호환 모드) | 기본값. DB를 설치하지 않고 실행 · 테스트 |
| 외부 접근을 인터페이스 뒤로 (`HttpProbe` · `TlsInspector` · `DnsResolver`) | 테스트가 가짜 구현으로 네트워크 없이 돈다. 외부 접근이 세 곳뿐이라 SSRF 가드를 한곳에서 건다 |
| 규칙 기반 판정 (AI 아님) | 같은 입력이면 같은 판정이 나와야 한다. AI는 3단계에서 설명에만 쓸 계획 |
| 메모리 스레드 풀(스레드 4 · 대기열 100) | 점검은 외부 응답 대기가 대부분이라 요청 스레드와 분리. 대신 재시작 정리 · 포화 503이 필요했다 |
| Next.js 16 (App Router) + rewrites | 브라우저는 같은 출처 `/api`를 부르고 Next.js가 백엔드로 넘겨 CORS 설정이 필요 없다 |

## 구조
```
src/main/java/dev/codesgy/mundansok/
├─ api/      REST 컨트롤러 · Problem Details 오류 응답 · 로그인 세션
├─ member/   회원 · 비밀번호 정책 · 로그인 시도 제한 · 비밀번호 재설정(메일은 개발용 로그)
├─ domain/   도메인 등록 · 정규화 · 회원별 DNS TXT 소유 인증
├─ scan/     점검 요청(쿨다운 · 조회 토큰) · 비동기 실행 · 점수 · 재시작 정리 · 지표
├─ check/    점검 항목 하나 = Check 구현 하나 (TLS · HTTPS 전환 · 보안 헤더 · 민감 파일 · CORS · 메일)
├─ net/      HTTP · TLS · DNS 접근 + AddressGuard(SSRF 방지)
└─ config/   보안(Spring Security) · 스레드 풀 · 설정 값 · Clock
src/main/resources/db/migration/   Flyway 스키마
frontend/                          Next.js 화면 (frontend/README.md)
monitoring/                        Prometheus 알림 규칙
docs/                              기획서 · 기획 산출물 · ADR · 문제 해결 기록
```

## 실행 방법
```bash
./gradlew bootRun   # 기본은 메모리 H2
```
PostgreSQL: `DATABASE_URL=jdbc:postgresql://... DATABASE_USERNAME=... DATABASE_PASSWORD=... ./gradlew bootRun`
환경변수 목록: [.env.example](.env.example) (Spring Boot는 `.env`를 자동으로 읽지 않으니 셸 · 실행 환경에 넣으세요)

화면: `cd frontend && npm install && API_BASE_URL=http://localhost:8080 npm run dev` → [frontend/README.md](frontend/README.md)

가입 → 로그인 → 도메인 등록 → TXT 인증 → 점검 순서로 씁니다. 메일 발송이 아직 없어서, 로컬에서 비밀번호 재설정을 시험하려면 `PASSWORD_RESET_LOG_LINK=true`로 띄우고 서버 로그의 링크를 엽니다(운영에서는 켜지 마세요).
배포 전(회원 기능 전)에 인증했던 도메인도 가입 후 다시 등록 · 인증해야 하고, 예전 결과 링크는 열리지 않습니다([ADR 0006](docs/adr/0006-per-member-domain-ownership.md)).

## 테스트 실행 방법
```bash
./gradlew test               # 백엔드 (JDK 21 toolchain, H2 + Flyway, 네트워크는 가짜 구현)
cd frontend && npm run lint  # 화면
```
PostgreSQL로 돌리려면 `DATABASE_URL=jdbc:postgresql://localhost:5432/<db> DATABASE_USERNAME=... DATABASE_PASSWORD=... ./gradlew test`.

CI(`.github/workflows/ci.yml`)는 PR마다 `./gradlew test`와 화면의 `npm run lint` · `npm run build`를 돌립니다.

## API
`GET` 외 요청에는 CSRF 헤더(`X-XSRF-TOKEN` ← `XSRF-TOKEN` 쿠키)가 필요합니다.

| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | `/api/auth/signup` · `/api/auth/login` · `/api/auth/logout` | 가입(바로 로그인) · 로그인(실패 많으면 429) · 로그아웃 |
| GET | `/api/auth/me` · `/api/auth/csrf` | 로그인한 회원(아니면 401) · CSRF 쿠키 받기 |
| POST | `/api/auth/password-reset/request` · `/confirm` | 재설정 링크 요청(항상 202) · 새 비밀번호 저장(기존 세션 끊김) |
| GET | `/api/domains` | 내 도메인 목록과 최근 점검 (로그인 필요) |
| POST | `/api/domains` | 도메인 등록, 내 인증용 TXT 레코드 안내 (로그인 필요) |
| POST | `/api/domains/{id}/verify` | 소유 인증 (로그인 필요, 내 값이 TXT에 있어야 함) |
| POST | `/api/domains/{id}/scans` | 점검 요청 (내가 인증한 도메인, 도메인당 10분에 한 번, 인증 24시간 지나면 TXT 재확인). 응답의 `accessToken`(공유 링크용 토큰)은 이때 한 번만 준다 |
| GET | `/api/scans/{id}` | 점수 · 위험도순 결과. 소유 인증한 회원이거나 `X-Scan-Token`(공유 링크)이 맞아야 함(아니면 404) |

자세한 명세: [docs/planning/07-api-spec.md](docs/planning/07-api-spec.md)

## 운영 · 관측성
- **지표**: `GET /actuator/prometheus` (actuator는 `health` · `prometheus`만 연다)
  | 지표 | 뜻 |
  |---|---|
  | `mundansok_check_duration_seconds{check, outcome}` | 점검 항목별 실행 시간. `outcome`은 `ok` · `failed`(예외로 끝남 · 내부 주소 차단) |
  | `mundansok_scan_rejected_total` | 점검 풀이 가득 차 거절한 점검 요청 수 |
  | `mundansok_scan_restart_cleaned_total` | 시작 시 재시작 정리로 FAILED 처리한 점검 수 |
  | `executor_active_threads` · `executor_queued_tasks` · `executor_queue_remaining_tasks` `{name="scanExecutor"}` | 점검 풀(스레드 4 · 대기열 100) 상태. Spring Boot가 자동으로 붙인다 |
- **재시작 정리**: 점검은 커밋 뒤 메모리 스레드 풀에서 돌기 때문에, 서버가 재시작되면 돌던 점검이 QUEUED · RUNNING으로 남는다.
  시작할 때(`ApplicationReadyEvent`) `mundansok.scan.stale-after`(기본 15분)보다 오래된 미완료 점검을
  `FAILED`(error: `서버 재시작으로 점검이 중단됨`)로 한 번에 바꾸고 WARN 로그를 남긴다. 기준보다 최근 것은 다른 서버가 돌리고 있을 수 있어 건드리지 않는다.
- **풀 포화**: 스레드와 대기열이 모두 차면 점검 요청은 `503 SCAN_QUEUE_FULL`로 거절하고, 방금 만든 QUEUED 기록은 지운다(쿨다운에 걸리지 않고 바로 다시 요청 가능).
- **알림 규칙**: [monitoring/prometheus-alerts.yml](monitoring/prometheus-alerts.yml) — 점검별 실패율 · 대기열 80% · 거절 발생 · 재시작 정리(정보) · 점검 멈춤.
  `promtool check rules monitoring/prometheus-alerts.yml`로 검증한다.

## 알려진 한계와 다음 계획
- **DNS 리바인딩**: IP 검사 뒤 HTTP · TLS 연결이 이름을 다시 풀어, 그 사이 IP가 바뀌면 검사를 우회할 수 있다 → 아직 대응 안 함, 검사한 IP로 직접 연결하도록 변경 예정(단계 미정)
- **소유 인증 유효 기간(24시간) 안에는** TXT를 지우거나 주인이 바뀌어도 점검할 수 있다(`mundansok.domain.verification-ttl`로 조정). 배포 전에 인증한 뒤 레코드를 지운 사용자는 다시 인증해야 한다
- 화면은 "확인하지 못함" 항목을 제목 끝(`…못함`)으로 구분한다. 점검별 상태 필드는 없다 ([ADR 0004](docs/adr/0004-unchecked-as-info-finding.md))
- 같은 도메인 점검 요청은 잠금으로 줄을 서므로, 인증 재확인(DNS 조회) 동안 뒤 요청이 기다린다. 대기 시간은 미측정
- CI의 `next build`는 Next.js 16.4.3의 보안 권고 안내로 실패할 수 있다 → Next.js 업그레이드 PR(#32) 필요 ([기록](docs/troubleshooting/frontend-not-checked-in-ci.md))
- **비밀번호 재설정 메일을 보내지 않는다**: `PasswordResetMailer`의 개발용 구현(로그)만 있다. 실제 메일 연동은 TODO ([ADR 0005](docs/adr/0005-session-auth-with-bcrypt.md))
- 세션 · 로그인 시도 카운터가 서버 메모리에 있다. 재시작하면 로그아웃되고, 여러 대로 띄우려면 Spring Session 등이 필요하다. 남의 이메일로 5번 틀려 그 계정을 15분 잠글 수 있다
- 팀(조직) 단위 관리 · 초대는 없다(FR-12의 남은 부분). 같은 도메인은 회원마다 각자 인증해 함께 본다. 회원 탈퇴 · 이메일 인증(가입 이메일이 본인 것인지 확인)도 없다
- 공유 링크(토큰 포함)를 가진 사람은 로그인 없이 결과를 볼 수 있고, 토큰 만료 · 폐기는 아직 없다
- 화면은 tsc · lint · build와 프록시를 거친 API 호출(curl)만 확인했고, 브라우저로 직접 눌러 보지는 않았다
- 서브도메인 탐색(인증서 투명성 로그)은 범위가 커서 MVP에서 뺐다
- TLS 1.0/1.1을 서버가 *지원하는지*는 JDK 클라이언트가 막아 확인할 수 없다 — 협상된 버전만 본다
- 오탐률은 미측정(기획상 테스트 도메인 30개로 측정 예정, [09-risk-ethics](docs/planning/09-risk-ethics.md))
- 다음 단계: AI 결과 설명(3단계), 정기 점검 · 메일 알림(4단계) — [docs/PLAN.md](docs/PLAN.md)

보안 정책 · 취약점 보고: [SECURITY.md](SECURITY.md) · 라이선스: [MIT](LICENSE)
