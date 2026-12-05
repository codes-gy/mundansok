# 0005. 회원 로그인은 이메일 + 비밀번호, BCrypt 해시와 서버 세션(HttpOnly 쿠키) + CSRF 토큰으로 한다

- 상태: 채택 (로그인 시도 제한 · 메모리 세션 부분은 [ADR 0009](0009-redis-session-and-progressive-login-delay.md), 메일 · 가입 응답 부분은 [ADR 0007](0007-account-mail-and-email-verification.md)로 대체)
- 날짜: 2026-12-05

## 맥락

- FR-12(회원가입 · 로그인)를 사용자가 **이메일 + 비밀번호** 방식으로 정했다. 소셜 로그인 · 매직 링크는 이번 범위가 아니다.
- 화면(Next.js)은 브라우저가 같은 출처의 `/api/*`를 부르고 Next.js가 백엔드로 넘긴다(`frontend/next.config.ts` rewrites). 그래서 쿠키가 별도 설정 없이 그대로 붙고 CORS가 필요 없다.
- 백엔드는 Spring Boot 4.1 · Spring Security 7.1(이번에 추가). 서버는 한 대로 돈다고 가정하고 있다(스레드 풀 · 재시작 정리도 메모리 기반, README "운영 · 관측성").
- 메일 발송 인프라가 없다. 비밀번호 재설정 링크를 실제로 보낼 수단이 없다.
- 로그인은 무차별 대입의 표적이 되므로 시도 제한이 필요하다.

## 결정

1. **비밀번호 해시: BCrypt(강도 10)** — `PasswordEncoderFactories.createDelegatingPasswordEncoder()`. 저장 값은 `{bcrypt}$2a$10$...` 형식이라, 나중에 Argon2 등으로 바꿔도 예전 해시를 읽을 수 있다.
2. **비밀번호 정책(NIST SP 800-63B 방향)**: 10~64자, UTF-8 72바이트 이하(BCrypt는 72바이트 뒤를 읽지 않아, 잘린 채 저장되지 않게 아예 거절), 이메일 · 이메일 앞부분과 다를 것, 한 글자 반복 아님, 흔한 비밀번호 목록(`PasswordPolicy.COMMON`)에 없음. 대문자 · 특수문자 강제 같은 조합 규칙은 두지 않는다.
3. **로그인 상태: 서버 세션** — `JSESSIONID` 쿠키(`HttpOnly`, `SameSite=Lax`, `Secure`는 `SESSION_COOKIE_SECURE`로), 유휴 30분(`SESSION_TIMEOUT`). 로그인 · 가입 때 세션 id를 바꾼다(세션 고정 방지).
4. **CSRF: Spring Security SPA 방식** — `XSRF-TOKEN` 쿠키(화면이 읽어야 해서 HttpOnly 아님)를 `X-XSRF-TOKEN` 헤더로 돌려보낸다. 로그인 요청도 CSRF 대상(로그인 CSRF 방지). 로그인하면 토큰을 새로 발급한다.
5. **로그인 시도 제한** — 메모리 카운터(`AttemptLimiter`). 같은 이메일 15분 안 5번, 같은 IP 15분 안 30번 틀리면 15분 동안 **맞는 비밀번호도 보지 않고** `429 LOGIN_TOO_MANY_ATTEMPTS`. 없는 이메일도 같은 오류(`401 INVALID_CREDENTIALS`) · 같은 BCrypt 비교 시간(더미 해시)으로 답해 가입 여부를 숨긴다. IP는 `server.forward-headers-strategy: native`로 내부망 프록시의 `X-Forwarded-For`만 믿는다.
6. **비밀번호 재설정** — 256비트 토큰, SHA-256만 저장, 30분 유효, 한 번만 사용, 새로 요청하면 예전 토큰 삭제, 같은 이메일 1시간 3번까지(넘으면 조용히 무시). 요청 응답은 가입 여부와 상관없이 항상 202. 재설정하면 그 회원의 **기존 세션을 모두 끊는다**(`SessionRegistry` + `ConcurrentSessionFilter`).
   메일은 `PasswordResetMailer` 인터페이스 뒤에 두고, 지금은 개발용 `LoggingPasswordResetMailer`만 있다. 링크 원문은 `PASSWORD_RESET_LOG_LINK=true`일 때만 로그에 찍는다(기본 false). **실제 메일 연동은 TODO.**
7. 로그인은 폼 로그인 필터 대신 JSON API(`AuthController`)로 받고, 필터가 하던 일(세션 id 교체 · 컨텍스트 저장 · 세션 등록 · CSRF 교체)은 `LoginSessions`가 한다. Spring Boot 기본 사용자(`user`/임의 비밀번호)는 꺼 둔다.

## 검토한 대안

| 대안 | 장점 | 단점 | 고르지 않은 이유 |
|---|---|---|---|
| **세션 + CSRF (채택)** | 서버에서 바로 끊을 수 있음(로그아웃 · 재설정 시 세션 만료). 토큰이 JavaScript에 노출되지 않음(HttpOnly). Spring Security 기본 지원 | 서버 메모리에 상태. 여러 대로 띄우면 세션 공유(Spring Session JDBC/Redis) 필요. CSRF 처리 필요 | — |
| JWT(Authorization 헤더, localStorage) | 서버 무상태, 여러 대 확장 쉬움 | XSS 한 번이면 토큰 탈취. 만료 전 강제 폐기에 별도 차단 목록 필요 | 같은 출처 프록시 구조라 쿠키가 더 단순하고, "재설정하면 기존 로그인 끊기"를 무상태로 하기 어렵다 |
| JWT를 HttpOnly 쿠키에 | XSS로 토큰을 읽지 못함 | 결국 CSRF 처리가 필요하고, 폐기 문제는 그대로 | 세션보다 나은 점이 이 서비스 규모에서 없다 |
| Argon2id 해시 | 메모리 하드, OWASP 1순위 | Spring Security에서 BouncyCastle 의존성 추가, 파라미터 조정 필요 | BCrypt도 OWASP 허용 목록이고 의존성이 없다. 위임 인코더라 나중에 옮길 수 있다 |
| 로그인 시도 제한을 DB · Redis에 | 재시작 · 여러 대에서도 유지 | 테이블 · 인프라 추가 | 지금은 한 대 운영. 한계로 기록하고 여러 대 전환 때 옮긴다 |
| 계정 영구 잠금(관리자 해제) | 대입을 확실히 막음 | 공격자가 남의 계정을 일부러 잠글 수 있음, 관리자 기능 없음 | 15분 임시 잠금 + 재설정으로 즉시 해제 |

## 결과

- 테스트: `AuthFlowTest`(가입 · 로그인 · 로그아웃 · 정책 · 중복 · 세션 id 교체 · 같은 오류 · 5회 잠금 · CSRF · 재설정 · 기존 세션 끊김 · 재사용 · 만료), `CsrfCookieTest`(쿠키 → 헤더 흐름, `SameSite=Lax`), `AttemptLimiterTest`(시계 고정).
- **한계**
  - 세션 · 로그인 시도 카운터 · 세션 목록이 서버 메모리에 있다. 재시작하면 모두 로그아웃되고 카운터가 초기화된다. 여러 대로 띄우려면 Spring Session(JDBC/Redis)과 공유 카운터가 필요하다.
  - 같은 이메일로 5번 틀리게 하면 남이 그 계정을 15분 잠글 수 있다(재설정으로 풀 수 있지만 메일 발송이 아직 없다).
  - 가입 API는 이미 가입한 이메일에 `409 EMAIL_TAKEN`을 준다. 가입 여부가 드러나는 대신 사용성을 택했다. 가입 · 재설정 요청에 IP별 제한은 없다.
  - 화면이 Next.js 뒤가 아닌 다른 출처에서 API를 부르면 쿠키 · CSRF 설정을 다시 봐야 한다.
  - 흔한 비밀번호 목록은 일부(26개)뿐이다. 유출 비밀번호 전체 대조(k-익명성 API 등)는 다음 작업.
