# 문단속 (Mundansok)

> 로그인한 회원이 소유를 인증한 도메인을 **공격 없이** 6가지 항목으로 점검해 점수와 고치는 방법을 알려 주는 외부 노출 점검 서비스 — 백엔드 자동 테스트 144개 통과(2026-12-05 로컬 `./gradlew test`, H2 · PostgreSQL 17, Redis 테스트 포함)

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
| 점검 대상이 내부망 주소로 풀리면 서버가 내부망을 대신 찌르는 도구(SSRF)가 될 수 있다. IP를 검사해도 연결할 때 이름을 다시 풀면 그사이 내부 IP로 바뀔 수 있다(DNS 리바인딩) | 이름을 한 번만 풀어 모든 IP를 검사하고, 검사한 IP로만 소켓을 연다. 이름은 Host 헤더, SNI, 인증서 검증에만 쓴다. 리다이렉트는 따라가지 않음 ([ADR 0010](docs/adr/0010-connect-only-to-vetted-ip.md)) | 두 번째 조회에 127.0.0.1을 주는 DNS에서 내부 서버가 받은 연결 1건에서 0건 (`DnsRebindingTest`) |
| 메모리 스레드 풀이라 서버가 재시작되면 점검이 QUEUED · RUNNING으로 영원히 남는다 | 시작할 때 오래된 미완료 점검을 FAILED로 정리, 풀이 가득 차면 503으로 거절하고 기록을 지움 ([운영 · 관측성](#운영--관측성)) | `ScanRecoveryTest` · `ScanRejectionTest` |
| 같은 도메인에 동시에 점검을 요청하면 모두 10분 쿨다운을 통과해 대상에 점검이 여러 번 나갔다 | 점검 요청 트랜잭션에서 도메인 행을 `SELECT ... FOR UPDATE`로 잠가 한 줄로 세움 ([ADR 0002](docs/adr/0002-serialize-scan-requests-with-domain-row-lock.md)) | 16개 동시 요청에서 점검 6~10개 → 1개 ([문제 해결 기록](docs/troubleshooting/scan-cooldown-race.md)) |
| 한 번 소유 인증하면 영구히 유효해, TXT를 지우거나 주인이 바뀐 도메인도 계속 점검할 수 있었다 | 인증은 24시간 유효, 지나면 점검 요청 때 TXT를 다시 확인해 갱신 또는 거절 ([ADR 0003](docs/adr/0003-domain-verification-ttl.md)) | 만료 + TXT 없음 202 → 403 `DOMAIN_VERIFICATION_EXPIRED` ([문제 해결 기록](docs/troubleshooting/domain-verification-never-expired.md)) |
| HTTPS 연결에 실패한 점검이 결과가 비어 화면에 "문제 없음"으로 나왔다 | 연결 실패 시 INFO "…확인하지 못함" 항목을 남기고 화면이 따로 표시 ([ADR 0004](docs/adr/0004-unchecked-as-info-finding.md)) | 빈 결과 → "확인하지 못함" ([문제 해결 기록](docs/troubleshooting/unchecked-shown-as-passed.md)) |
| 인증된 도메인은 이름만 알면 누구나 점검을 요청하고 결과를 볼 수 있었다(인증이 사람이 아니라 도메인에 붙고, 인증 값도 도메인마다 하나) | 이메일 + 비밀번호 회원(BCrypt · 세션 쿠키 · CSRF · 로그인 시도 제한, [ADR 0005](docs/adr/0005-session-auth-with-bcrypt.md)), 회원별 소유 인증 값 · 인증한 회원과 공유 링크만 결과 조회([ADR 0006](docs/adr/0006-per-member-domain-ownership.md)) | 비로그인 점검 요청 202 → 401, 남의 TXT로 인증 불가, 권한 없는 결과 조회 404 ([문제 해결 기록](docs/troubleshooting/anyone-could-scan-verified-domain.md)) |
| 남의 이메일로 5번 틀리면 주인이 15분 잠기고, 가입 API(409)로 가입 여부를 제한 없이 알 수 있었다. 세션 · 실패 횟수가 서버 메모리라 여러 대로 못 띄웠다 | (이메일, IP) 쌍 · 이메일 · IP별 점진적 지연 + `Retry-After`, `redis` 프로필(Spring Session Data Redis + Redis 시도 기록)([ADR 0009](docs/adr/0009-redis-session-and-progressive-login-delay.md)) · 가입은 항상 202 + 확인 메일(SMTP, 커밋 뒤 비동기)([ADR 0007](docs/adr/0007-account-mail-and-email-verification.md)) | 공격자가 찔러도 주인(다른 IP) 로그인 429 → 200, 중복 가입 409 → 202(같은 본문), 서버 두 대에서 세션 · 강제 만료 · 실패 횟수 공유 ([기록](docs/troubleshooting/account-lockout-abuse-and-signup-enumeration.md)) |
| 동시에 보낸 로그인 요청이 시도 제한을 넘고, 같은 재설정 토큰을 여러 번 쓸 수 있었다(4차 리뷰) | 확인과 세기를 원자적 연산 하나로, 토큰은 조건부 UPDATE | 동시 20개 중 비밀번호 비교 20 → 5, 토큰 성공 4 → 1 ([기록](docs/troubleshooting/login-limit-race-and-reset-token-reuse.md)) |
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
| Spring Session Data Redis(`redis` 프로필) | 서버 여러 대가 세션 · 로그인 시도 기록을 공유하고, 회원 이름 색인으로 다른 서버의 세션도 끊는다. 한 대 운영 · 개발은 Redis 없이 메모리 ([ADR 0009](docs/adr/0009-redis-session-and-progressive-login-delay.md)) |
| Spring Mail(SMTP) | 메일 업체에 묶이지 않고 설정만으로 연결. 테스트는 GreenMail로 실제 발송 없이 확인 ([ADR 0007](docs/adr/0007-account-mail-and-email-verification.md)) |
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
├─ member/   회원 · 비밀번호 정책 · 점진적 로그인 지연(메모리 · Redis) · 이메일 확인 · 재설정 · 탈퇴 · 계정 메일(SMTP)
├─ domain/   도메인 등록 · 정규화 · 회원별 DNS TXT 소유 인증
├─ scan/     점검 요청(쿨다운 · 조회 토큰) · 비동기 실행 · 점수 · 재시작 정리 · 지표
├─ schedule/ 매주 자동 점검, 알림 메일 발송(여러 서버 중 한 곳만), 수신 거부
├─ check/    점검 항목 하나 = Check 구현 하나 (TLS · HTTPS 전환 · 보안 헤더 · 민감 파일 · CORS · 메일)
├─ net/      HTTP · TLS · DNS 접근 + AddressGuard(SSRF 방지)
└─ config/   보안(Spring Security) · 세션 저장소(메모리 · Redis) · 스레드 풀 · 설정 값 · Clock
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

가입 → 확인 메일의 링크 → 로그인 → 도메인 등록 → TXT 인증 → 점검 순서로 씁니다.
- 메일: 기본은 보내지 않고 로그만 남깁니다. 로컬에서 링크를 보려면 `MAIL_LOG_LINKS=true`(운영에서는 켜지 마세요). 실제로 보내려면 `MAIL_ENABLED=true` + `SMTP_HOST` · `SMTP_PORT` · `SMTP_USERNAME` · `SMTP_PASSWORD` · `MAIL_FROM` · `APP_BASE_URL`.
  로컬에서 메일 화면까지 보려면 MailHog 같은 개발용 SMTP를 띄우고 `SMTP_HOST=localhost SMTP_PORT=1025 SMTP_AUTH=false SMTP_STARTTLS=false`.
- 서버 여러 대: `SPRING_PROFILES_ACTIVE=redis REDIS_HOST=... ./gradlew bootRun` — 세션 · 로그인 시도 기록을 Redis에 둡니다([ADR 0009](docs/adr/0009-redis-session-and-progressive-login-delay.md)).
배포 전(회원 기능 전)에 인증했던 도메인도 가입 후 다시 등록 · 인증해야 하고, 예전 결과 링크는 열리지 않습니다([ADR 0006](docs/adr/0006-per-member-domain-ownership.md)).

## 테스트 실행 방법
```bash
./gradlew test                          # 백엔드 (JDK 21 toolchain, H2 + Flyway, 네트워크 · 메일은 가짜 구현, SMTP는 테스트 안의 GreenMail)
cd frontend && npm run lint && npm test # 화면 (npm test: node --test)
```
PostgreSQL로 돌리려면 `DATABASE_URL=jdbc:postgresql://localhost:5432/<db> DATABASE_USERNAME=... DATABASE_PASSWORD=... ./gradlew test`.

Redis 테스트(`RedisAttemptStoreTest`, 서버 두 대를 띄우는 `MultiServerSessionTest`)는 `MUNDANSOK_TEST_REDIS_HOST`(와 `MUNDANSOK_TEST_REDIS_PORT`)가 있을 때만 돕니다. 예: `docker run -d -p 6379:6379 redis:7-alpine` 뒤 `MUNDANSOK_TEST_REDIS_HOST=localhost ./gradlew test`.

CI(`.github/workflows/ci.yml`)는 PR마다 `./gradlew test`(redis 서비스 컨테이너 포함)와 화면의 `npm run lint` · `npm test` · `npm run build`를 돌립니다. CodeQL(`codeql.yml`, Java · TypeScript)은 PR과 주 1회, Dependabot은 gradle · npm · github-actions를 주 1회 봅니다.

## API
`GET` 외 요청에는 CSRF 헤더(`X-XSRF-TOKEN` ← `XSRF-TOKEN` 쿠키)가 필요합니다.

| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | `/api/auth/signup` | 가입 요청. 항상 202 + 확인 메일(이미 가입한 이메일이면 안내 메일). 로그인되지 않음. IP당 1시간 10번 |
| POST | `/api/auth/email-verification/confirm` · `/resend` | 확인 링크의 토큰으로 이메일 확인 · 확인 메일 다시 받기(로그인 필요) |
| POST | `/api/auth/login` · `/api/auth/logout` | 로그인(실패가 쌓이면 429 + `Retry-After`) · 로그아웃 |
| GET | `/api/auth/me` · `/api/auth/csrf` | 로그인한 회원과 `emailVerified`(아니면 401) · CSRF 쿠키 받기 |
| DELETE | `/api/auth/me` | 탈퇴(비밀번호 재확인, 모든 세션 끊김, [ADR 0008](docs/adr/0008-member-withdrawal-data-policy.md)) |
| POST | `/api/auth/password-reset/request` · `/confirm` | 재설정 링크 요청(항상 202) · 새 비밀번호 저장(기존 세션 끊김) |
| GET | `/api/domains` | 내 도메인 목록과 최근 점검 (로그인 + 이메일 확인 필요, `/api/domains/**` 모두 같음 — 아니면 403 `EMAIL_NOT_VERIFIED`) |
| POST | `/api/domains` | 도메인 등록, 내 인증용 TXT 레코드 안내 (로그인 필요) |
| POST | `/api/domains/{id}/verify` | 소유 인증 (로그인 필요, 내 값이 TXT에 있어야 함) |
| POST | `/api/domains/{id}/scans` | 점검 요청 (내가 인증한 도메인, 도메인당 10분에 한 번, 인증 24시간 지나면 TXT 재확인). 응답의 `accessToken`(공유 링크용 토큰)은 이때 한 번만 준다 |
| GET | `/api/domains/{id}/scans` | 점검 이력(최근 것부터 100건, 점수 추이 화면용). 내가 인증한 도메인만, 인증 24시간 지나면 TXT 재확인 |
| PUT | `/api/domains/{id}/weekly-scan` | 매주 자동 점검과 메일 알림 켜고 끄기. 기본은 꺼짐, 켤 때만 소유 인증 필요([ADR 0011](docs/adr/0011-weekly-scan-and-alert-mail.md)) |
| GET | `/api/scans/{id}` | 점수 · 위험도순 결과. 소유 인증한 회원이거나 `X-Scan-Token`(공유 링크)이 맞아야 함(아니면 404) |
| POST | `/api/scan-alerts/unsubscribe` | 알림 메일의 수신 거부 링크. 로그인 없이 토큰으로 그 도메인만 끈다 |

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
- **자동 점검**: 서버마다 1분에 한 번 할 일을 보고, DB에서 맡은 한 서버만 점검하고 메일을 보낸다. 특정 서버에서 끄려면 `SCHEDULE_ENABLED=false`.
- **알림 규칙**: [monitoring/prometheus-alerts.yml](monitoring/prometheus-alerts.yml) — 점검별 실패율 · 대기열 80% · 거절 발생 · 재시작 정리(정보) · 점검 멈춤.
  `promtool check rules monitoring/prometheus-alerts.yml`로 검증한다.

## 알려진 한계와 다음 계획
- **소유 인증 유효 기간(24시간) 안에는** TXT를 지우거나 주인이 바뀌어도 점검할 수 있다(`mundansok.domain.verification-ttl`로 조정). 배포 전에 인증한 뒤 레코드를 지운 사용자는 다시 인증해야 한다
- 화면은 "확인하지 못함" 항목을 제목 끝(`…못함`)으로 구분한다. 점검별 상태 필드는 없다 ([ADR 0004](docs/adr/0004-unchecked-as-info-finding.md))
- 같은 도메인 점검 요청은 잠금으로 줄을 선다. 인증 재확인(DNS 조회)은 4차 리뷰에서 잠금 앞으로 옮겼다
- CI의 `next build`는 Next.js 16.4.3의 보안 권고 안내로 실패할 수 있다 → Next.js 업그레이드 PR(#32) 필요 ([기록](docs/troubleshooting/frontend-not-checked-in-ci.md))
- **계정 메일은 실제 SMTP 서비스에 붙여 보지 않았다**: GreenMail(테스트 안 SMTP)로만 확인했다. 배포 전에 `SMTP_*`와 보내는 도메인의 SPF · DKIM을 맞춰야 한다. 메일은 커밋 뒤 메모리 대기열로 보내 서버가 죽으면 유실될 수 있다([ADR 0007](docs/adr/0007-account-mail-and-email-verification.md))
- 가입 응답 시간이 새 이메일 · 기존 이메일에서 같은지는 구조로 맞췄고 측정하지 않았다(미측정)
- 기본(프로필 없음)은 세션 · 시도 기록이 서버 메모리라 재시작하면 로그아웃된다. 여러 대는 `redis` 프로필. Redis가 내려가면 redis 프로필의 로그인이 실패한다. 여러 IP에서 한 계정을 계속 찌르면(이메일 전체 20번) 주인도 지연된다([ADR 0009](docs/adr/0009-redis-session-and-progressive-login-delay.md))
- V3까지 가입한 회원은 이메일 확인 전으로 바뀐다(V4). 로그인 뒤 확인 메일을 다시 받아야 도메인 기능을 쓴다
- 팀(조직) 단위 관리 · 초대는 없다(FR-12의 남은 부분). 같은 도메인은 회원마다 각자 인증해 함께 본다
- 공유 링크(토큰 포함)를 가진 사람은 로그인 없이 결과를 볼 수 있고, 토큰 만료 · 폐기는 아직 없다
- 화면은 tsc · lint · `npm test`(이동 주소 검사)와 API 호출만 확인했고, 브라우저로 직접 눌러 보지는 않았다
- 서브도메인 탐색(인증서 투명성 로그)은 범위가 커서 MVP에서 뺐다
- TLS 1.0/1.1을 서버가 *지원하는지*는 JDK 클라이언트가 막아 확인할 수 없다 — 협상된 버전만 본다
- 오탐률은 미측정(기획상 테스트 도메인 30개로 측정 예정, [09-risk-ethics](docs/planning/09-risk-ethics.md))
- 매주 자동 점검의 알림 메일은 많아야 한 번 보낸다. 보내는 중에 서버가 죽으면 그 메일은 가지 않는다. `MAIL_ENABLED`가 꺼져 있으면 점검만 하고 알리지 않는데, 화면은 이를 알려 주지 않는다([ADR 0011](docs/adr/0011-weekly-scan-and-alert-mail.md))
- 개인정보처리방침 문서가 없다. 배포 전에 만들고 이메일 이용 목적에 자동 점검 알림을 넣어야 한다
- 다음 단계: AI 결과 설명(3단계), [docs/PLAN.md](docs/PLAN.md)

보안 정책 · 취약점 보고: [SECURITY.md](SECURITY.md) · 라이선스: [MIT](LICENSE)
