# 보안 정책

문단속은 남의 서버에 요청을 보내는 서비스라, 문단속 자체의 취약점과 점검이 남용되는 경우를 모두 보안 문제로 다룹니다.

## 취약점 보고 방법

- **공개 이슈 · PR에 취약점 상세(재현 방법, 공격 URL, 결과 화면)를 쓰지 마세요.**
- GitHub 비공개 취약점 보고(Security 탭 → *Report a vulnerability*)를 쓰는 것이 원칙입니다.
  <!-- TODO: 2026-12-04 기준 이 저장소의 private vulnerability reporting 이 꺼져 있음(확인: gh api repos/codes-gy/mundansok/private-vulnerability-reporting → enabled:false). 메인테이너가 켜야 함 -->
  이 기능이 꺼져 있으면, 제목을 `보안 문의`로 한 이슈에 **연락 요청만** 남겨 주세요. 메인테이너가 비공개로 연락할 방법을 안내합니다.
- 보고에 넣어 주면 좋은 것: 영향받는 API · 화면, 재현 단계, 예상 영향, 확인한 커밋.
- 응답 기한은 정해 두지 않았습니다(개인 · 소규모 프로젝트). 받은 보고는 확인되는 대로 답합니다.

### 내 서버가 문단속에 점검당했다면

점검 요청의 User-Agent는 `MundansokScanner/0.1 (+https://github.com/codes-gy/mundansok)`입니다(`application.yaml`의 `mundansok.scan.user-agent`).
소유 인증을 하지 않은 도메인이 점검됐다고 생각되면 위와 같은 방법으로 알려 주세요.

## 지원 버전

릴리스 버전이 없습니다. 기본 브랜치(`develop`)의 최신 코드만 고칩니다.

## 스캐너가 하는 것

코드에서 확인한 동작만 적었습니다.

- **로그인한 회원이 DNS TXT로 소유를 인증한 도메인만 점검**합니다. 인증 값은 회원 × 도메인마다 무작위 128비트라, 다른 사람이 넣어 둔 TXT 레코드로는 인증되지 않습니다(`DomainService`, [ADR 0006](docs/adr/0006-per-member-domain-ownership.md)).
- 외부 접근은 세 가지뿐입니다: HTTP(S) `GET`(`JdkHttpProbe`), 443 포트 TLS 연결(`JdkTlsInspector`), DNS 조회(`JndiDnsResolver`).
- 대상 호스트의 이름을 한 번만 풀어 **모든 IP**를 검사하고, 사설, 루프백, 링크 로컬, 와일드카드(0.0.0.0, ::), 멀티캐스트, CGNAT(100.64.0.0/10), 예약 대역, IPv6 ULA(fc00::/7), NAT64, 6to4, Teredo 주소가 하나라도 있으면 요청하지 않습니다. IPv4를 담은 IPv6는 안의 IPv4로 판단합니다(`AddressGuard`, SSRF 방지).
- **검사한 IP로만 연결**합니다. 연결할 때 이름을 다시 풀지 않아 DNS 응답이 바뀌어도 내부망에 닿지 않습니다. 원래 이름은 Host 헤더, TLS SNI, 인증서 검증에만 씁니다([ADR 0010](docs/adr/0010-connect-only-to-vetted-ip.md)).
- 리다이렉트를 따라가지 않고, 연결마다 전체 5초 제한(`mundansok.scan.http-timeout`), 응답 본문은 앞 2KB만 읽습니다(`BODY_LIMIT = 2048`).
- 같은 도메인은 (인증한 회원이 여럿이어도) 10분에 한 번만 점검합니다(`mundansok.scan.cooldown`). 동시에 요청해도 도메인 행 잠금으로 한 번만 통과합니다([ADR 0002](docs/adr/0002-serialize-scan-requests-with-domain-row-lock.md)).
- 소유 인증은 24시간 동안 유효합니다(`mundansok.domain.verification-ttl`). 지나면 점검을 요청할 때 TXT 레코드를 다시 확인하고, 없으면 점검하지 않습니다([ADR 0003](docs/adr/0003-domain-verification-ttl.md)).
- 민감 파일은 정해진 경로 목록(`.git`, `.svn`, `.DS_Store`, `.env`, Actuator, `server-status`, `phpinfo.php`, OpenAPI 문서)만 확인하고, **파일 내용은 저장하지 않고** "노출됨"과 근거 요약만 남깁니다.
- 점검 결과는 **그 도메인을 소유 인증한 회원**이거나, 점검을 요청한 회원이 건넨 **공유 링크(조회 토큰)**가 있어야 볼 수 있습니다. 서버에는 토큰의 SHA-256만 저장합니다([ADR 0001](docs/adr/0001-scan-result-access-token.md) · [ADR 0006](docs/adr/0006-per-member-domain-ownership.md)).

## 회원 · 로그인 (FR-12)

코드에서 확인한 동작입니다([ADR 0005](docs/adr/0005-session-auth-with-bcrypt.md)).

- 비밀번호는 **BCrypt(강도 10)** 해시만 저장합니다(`{bcrypt}` 접두어, `DelegatingPasswordEncoder`). 원문 · 재설정 토큰 원문은 저장 · 로그하지 않습니다(개발용 링크 로그 옵션 제외).
- 비밀번호 정책: 10~64자, UTF-8 72바이트 이하, 이메일과 다름, 흔한 비밀번호 거절(`PasswordPolicy`).
- 로그인 상태는 서버 세션(`JSESSIONID`: HttpOnly, SameSite=Lax, HTTPS 배포 시 `SESSION_COOKIE_SECURE=true`). 로그인 · 가입 때 세션 id를 바꿉니다.
- 상태를 바꾸는 요청은 모두 CSRF 토큰(`XSRF-TOKEN` 쿠키 → `X-XSRF-TOKEN` 헤더)이 필요합니다. 로그인 요청도 포함합니다.
- 로그인 점진적 지연([ADR 0009](docs/adr/0009-redis-session-and-progressive-login-delay.md)): (이메일, IP) 쌍 5번 · 이메일 20번 · IP 30번까지는 바로, 그 뒤로는 5초부터 두 배씩(최대 15분) 기다려야 다음 시도를 받습니다(429 + `Retry-After`). 쌍으로 세서 공격자 한 곳이 주인 계정을 잠그지 못합니다. 없는 이메일과 틀린 비밀번호는 같은 응답입니다.
- 가입: 항상 202. 이미 가입한 이메일이면 그 주소로 안내 메일만 갑니다(응답으로 가입 여부를 알려 주지 않음). 같은 IP 1시간 10번. 이메일 확인 전에는 도메인 기능을 쓸 수 없습니다([ADR 0007](docs/adr/0007-account-mail-and-email-verification.md)).
- 탈퇴: 비밀번호 재확인 뒤 계정 · 소유 인증 · 토큰 삭제, 점검 기록은 요청자 · 공유 링크를 지워 남기고 모든 세션을 끊습니다([ADR 0008](docs/adr/0008-member-withdrawal-data-policy.md)).
- 비밀번호 재설정: 256비트 토큰(SHA-256 저장) · 30분 · 한 번만 · 같은 이메일 1시간 3번까지 · 요청 응답은 가입 여부와 무관하게 202 · 재설정하면 그 회원의 기존 세션을 모두 끊습니다.
- 계정 메일은 `MAIL_ENABLED=true`일 때 SMTP로 보냅니다(커밋 뒤 별도 스레드). 끈 상태에서 링크를 로그에 남기는 옵션(`MAIL_LOG_LINKS`, 예전 `PASSWORD_RESET_LOG_LINK`, 기본 false)이 있습니다. **운영에서 켜면 로그를 볼 수 있는 사람이 아무 계정이나 가져갈 수 있습니다.** SMTP 비밀번호는 환경변수(`SMTP_PASSWORD`)로만 넣으세요.
- 매주 자동 점검([ADR 0011](docs/adr/0011-weekly-scan-and-alert-mail.md)): 회원이 직접 켠 도메인만, 점검 직전에 소유를 다시 확인하고 요청합니다. 알림 메일에는 항목 제목만 싣고 노출된 주소는 싣지 않습니다. 수신 거부 토큰은 256비트 난수(SHA-256 저장)이고 그 도메인의 알림을 끄는 데만 쓰입니다. 발송 기록에는 이메일을 남기지 않고, 탈퇴하면 지웁니다.

## 스캐너가 하지 않는 것

- (점검 대상에 대한) 로그인 시도, 비밀번호 대입, 포트 스캔, 취약점 공격 코드 실행, `GET` 외의 HTTP 메서드
- 서브도메인 탐색(인증서 투명성 로그 등)
- 판정에 AI 사용 — 판정은 규칙으로만 합니다

## 알려진 한계

| 한계 | 내용 | 계획 |
|---|---|---|
| 공유 링크 = 열람 권한 | 결과 주소의 `#t=` 뒤 토큰을 가진 사람은 로그인 없이 결과를 볼 수 있습니다. 토큰은 소유 인증한 회원에게만 발급되지만, 만료 · 폐기 기능이 없습니다 | 미정 |
| 세션 · 로그인 시도 기록이 기본은 서버 메모리에 | 기본 설정은 재시작하면 모두 로그아웃되고 기록이 초기화됩니다 | 여러 대 · 재시작에 유지하려면 `redis` 프로필(ADR 0009). Redis가 내려가면 로그인이 실패합니다 |
| 계정 지연 악용(일부 남음) | 여러 IP에서 한 계정을 20번 넘게 찌르면 주인도 지연됩니다(최대 15분씩). 한 곳에서는 주인에게 영향이 없습니다 | 재설정으로 풀림. CAPTCHA는 다음 후보 |
| 가입 여부 노출(응답 시간) | 응답 본문은 같고, 응답 시간은 구조(BCrypt 1회 + 비동기 메일)로 맞췄지만 측정하지 않았습니다 | 측정 필요 |
| 메일 유실 | 메일은 메모리 대기열로 보내 서버가 죽거나 SMTP가 실패하면 사라집니다(로그만 남음) | 사용자 재요청. 필요하면 DB outbox |
| 자동 점검 알림 유실 | 중복 발송을 막으려고 많아야 한 번 보냅니다. 보내는 중에 서버가 죽거나 메일 서버가 받았는지 모르는 실패는 다시 보내지 않습니다 | 결과는 점검 이력에서 볼 수 있고 다음 주에 다시 점검합니다 |
| 소유 인증 유효 기간 안의 변경 | 인증은 24시간 유효합니다. 그 사이에 TXT 레코드를 지우거나 도메인 주인이 바뀌어도 최대 24시간은 점검할 수 있습니다 | 필요하면 `mundansok.domain.verification-ttl`을 줄입니다 |
| TLS 1.0/1.1 지원 여부 | JDK 클라이언트가 막아 *협상된* 버전만 봅니다 | — |
| 요청 속도 제한 | 도메인별 쿨다운 · 로그인 지연 · 가입 IP 제한 외에 IP별 요청 제한(등록 · 인증 API)은 없습니다 | 열린 PR #28의 `ratelimit/` 참고(docs/MERGE_PLAN.md) |

## 비밀값

`.env`, DB 비밀번호, 키를 커밋하지 마세요. 필요한 환경변수 이름은 [.env.example](.env.example)에 있습니다.
