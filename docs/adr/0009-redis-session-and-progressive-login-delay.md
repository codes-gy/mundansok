# 0009. 서버 여러 대는 redis 프로필(Spring Session Data Redis + Redis 시도 기록)로, 로그인 제한은 고정 잠금 대신 (이메일, IP) 쌍 기준 점진적 지연으로 한다

- 상태: 채택 (ADR 0005의 "로그인 시도 제한" · "서버 메모리 세션" 부분을 대체)
- 날짜: 2026-12-05

## 맥락

- ADR 0005: 세션 · 로그인 실패 카운터 · 세션 목록(`SessionRegistryImpl`)이 서버 메모리에 있었다. 서버를 두 대 띄우면 한 대에서 로그인한 세션을 다른 대가 모르고, 실패 횟수도 서버마다 따로 세며, 비밀번호를 재설정해도 다른 서버의 세션은 끊기지 않는다.
- 같은 이메일로 15분에 5번 틀리면 15분 고정 잠금이었다. **아무나** 남의 이메일로 5번 틀려 주인을 15분 동안 못 들어오게 할 수 있었다(계정 잠금 악용).
- 4차 리뷰에서 "확인 → 비교 → 기록"이 나뉘어 동시 요청이 한도를 넘는 경쟁 상태를 찾아 고쳤다(#36). 공유 저장소에서도 원자성이 유지돼야 한다.

## 결정

1. **저장소 선택은 프로필로**
   - 기본(프로필 없음): 메모리 세션 + `InMemoryAttemptStore` + `SessionRegistryImpl`. 개발 · 테스트 · 한 대 운영용이고 Redis 없이 뜬다(Redis · Spring Session 자동 설정을 `spring.autoconfigure.exclude`로 꺼 둠).
   - `redis` 프로필(`SPRING_PROFILES_ACTIVE=redis`, `REDIS_HOST` · `REDIS_PORT` · `REDIS_PASSWORD`): Spring Session Data Redis **색인 저장소**(`repository-type: indexed`, namespace `mundansok:session`) + `RedisAttemptStore` + `SpringSessionBackedSessionRegistry`.
   - 회원 세션 색인 키는 `MemberPrincipal.getName()` = `member:<id>`(이메일 대신 바뀌지 않는 id). 재설정 · 탈퇴 때 이 이름으로 모든 서버의 세션을 찾아 만료시킨다.
2. **점진적 지연**(`AttemptPolicy`): 정한 횟수까지는 바로 시도하고, 그 뒤로는 시도할 때마다 `base-delay`(5초)부터 두 배씩, 최대 `max-delay`(15분)를 기다려야 다음 시도를 받는다. 마지막 지연이 끝나고 `window`(15분) 동안 시도가 없으면 잊는다. 기다리는 동안의 요청은 비밀번호를 보지 않고 `429 LOGIN_TOO_MANY_ATTEMPTS` + `Retry-After`(초)로 답하고 세지도 않는다.
3. **세 가지 키를 따로 센다**

   | 키 | 바로 시도할 수 있는 횟수 | 막는 공격 |
   |---|---|---|
   | (이메일, IP) 쌍 | 5 | 한 곳에서 한 계정을 대입. **공격자 IP에서만 지연되므로 주인은 다른 곳에서 바로 로그인한다** |
   | 이메일 전체 | 20 | 여러 IP에서 한 계정을 대입 |
   | IP 전체 | 30 | 한 IP에서 여러 계정을 돌아가며 대입 |

   비밀번호가 맞으면 쌍 · 이메일 기록을 지우고 IP 기록은 하나 되돌린다. 비밀번호를 재설정하면 이메일 기록을 지운다.
4. **원자성**: 메모리는 `ConcurrentHashMap.compute`, Redis는 Lua 스크립트 하나로 "기다려야 하나 확인 → 세기"를 처리한다. 시각은 앱의 `Clock` 값을 넘겨 두 구현이 같은 계산을 하고, Redis 키 만료(`PEXPIRE`)는 정리용이다. 두 구현은 같은 테스트(`AttemptStoreContract`)를 통과한다.
5. 같은 저장소로 가입 요청(IP당 1시간 10번) · 재설정 메일(이메일당 1시간 3통) · 확인 메일(이메일당 1시간 3통)도 센다(지연이 늘지 않는 고정 한도).

## 검토한 대안

| 대안 | 장점 | 단점 | 고르지 않은 이유 |
|---|---|---|---|
| **Spring Session Redis + Redis 카운터 (채택)** | 세션 · 카운터 · 강제 만료를 한 인프라로. Spring Security와 바로 붙음 | Redis 운영 필요, 세션이 JDK 직렬화 | 과제 지시(Spring Session Data Redis). 직렬화 대상은 우리 타입(`MemberPrincipal`)과 Spring Security 타입뿐 |
| Spring Session JDBC | 이미 있는 PostgreSQL 사용 | 매 요청 DB 쓰기, 카운터는 따로 구현 | 요청마다 세션 갱신이 DB 부하가 된다 |
| 고정 잠금 유지 + 이메일만 | 단순 | 계정 잠금 악용 | 과제 목적 |
| CAPTCHA | 자동화를 크게 줄임 | 외부 서비스 · 화면 작업, 접근성 | 다음 단계 후보로 남김 |
| 지연을 서버에서 sleep | 클라이언트가 몰라도 됨 | 요청 스레드를 붙잡아 DoS에 약함 | 즉시 429 + Retry-After가 낫다 |
| 기본도 Redis | 설정 하나 | 로컬 개발 · CI에 Redis 필수 | 한 대 운영에는 메모리로 충분 |

## 결과

- 테스트
  - `InMemoryAttemptStoreTest` · `RedisAttemptStoreTest`(같은 계약: 지연 두 배 · 상한 · 막힌 동안 안 셈 · 잊기 · release/reset · 24스레드 동시 호출에 정확히 3번 통과)
  - `MultiServerSessionTest`: 같은 Redis · 같은 DB로 **서버 두 대를 실제로 띄워** A에서 로그인한 세션으로 B를 쓰고, B에서 요청한 재설정을 A에서 완료하면 처음 세션이 A · B 모두에서 401. 두 서버를 번갈아 5번 틀리면 6번째는 429 + `Retry-After`.
  - `AuthFlowTest`: 같은 곳에서 5번 틀리면 429 + `Retry-After`, 다른 IP에서 6번 찔러도 주인은 로그인.
  - Redis 테스트는 `MUNDANSOK_TEST_REDIS_HOST`가 있을 때만 돈다. CI는 redis 서비스 컨테이너를 붙여 돌린다.
- 한계
  - 이메일 전체 키(20번)는 여러 IP를 가진 공격자가 계속 찌르면 주인도 지연된다(최대 15분씩). 고정 잠금보다는 약하지만 완전히 없앨 수는 없다. 비밀번호 재설정으로 풀린다.
  - IP는 `X-Forwarded-For`를 믿는 프록시 설정(`server.forward-headers-strategy: native`, 내부망 프록시만)에 달려 있다.
  - Redis가 내려가면 redis 프로필의 로그인 · 세션이 모두 실패한다(메모리로 자동 전환하지 않음). Redis 고가용성은 운영 설정으로 맞춰야 한다.
  - 세션을 Redis로 옮기면 기존 메모리 세션은 사라진다(전환 시 모두 다시 로그인).
