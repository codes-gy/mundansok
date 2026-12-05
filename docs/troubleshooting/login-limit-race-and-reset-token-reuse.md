# 동시에 보낸 로그인 요청이 시도 제한을 넘고, 재설정 토큰을 여러 번 쓸 수 있었다

## 문제(왜 중요했나)

- 로그인 시도 제한(같은 이메일 15분 5번)은 비밀번호 대입을 막는 유일한 장치다. 그런데 요청을 **동시에** 보내면 한도와 상관없이 모두 비밀번호 비교까지 갔다.
- 비밀번호 재설정 토큰은 "한 번만 사용"이라고 문서(ADR 0005)에 적었는데, 같은 토큰으로 동시에 보낸 요청이 모두 성공했다.
- 4차 독립 리뷰(#36)에서 찾았다.

## 분석

- 원인 1: `MemberService.authenticate`(3차)가 `blockedFor(키)`로 막혔는지 보고 → BCrypt 비교(수십~수백 ms) → 실패하면 `recordFailure`. 확인과 기록 사이가 길어서 동시에 들어온 요청이 모두 "안 막힘"을 봤다.
- 원인 2: `confirmPasswordReset`이 토큰을 읽어 `usableAt`을 확인하고, 나중에 엔티티의 `usedAt`을 채웠다. 잠금이나 조건이 없어서 동시 요청이 모두 확인을 통과했다.
- 재현: `MemberServiceRaceTest`. 같은 이메일에 틀린 비밀번호 20개를 `CountDownLatch`로 동시에 출발시킨 경우와, 같은 토큰으로 confirm 4개를 동시에 보낸 경우.
- 대안 비교
  - DB 행 잠금(`SELECT … FOR UPDATE`): 카운터가 메모리 · Redis에 있어 맞지 않음.
  - 확인과 세기를 원자적 연산 하나로(선택): 메모리는 `ConcurrentHashMap.compute`, Redis는 Lua 스크립트. 시도를 미리 세고 성공하면 되돌린다.
  - 토큰은 조건부 UPDATE(`used_at IS NULL`일 때만): 뒤 요청은 앞 요청이 커밋한 뒤 0행이 돼 실패한다. PostgreSQL READ COMMITTED에서도 같은 동작.

## 조치

- #36 커밋 254ca2c: `AttemptLimiter.tryAcquire`/`release`, `PasswordResetTokenRepository.markUsedIfUnused`.
- phase4: 같은 원자성을 `AttemptStore`(메모리 · Redis) 계약으로 옮겼다(ADR 0009). `AttemptStoreContract`의 24스레드 동시 호출 테스트를 두 구현 모두 통과한다.

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| 동시 20개 요청 중 비밀번호 비교까지 간 수(한도 5) | 20 | 5 이하(나머지 429) |
| 같은 재설정 토큰 동시 4개 중 성공 | 4 | 1 |

측정 방법: `MemberServiceRaceTest`를 수정 전 코드(#36 06f89db)에 얹어 실행한 실패 메시지(`INVALID_CREDENTIALS` 20개, `["OK","OK","OK","OK"]`)와 수정 뒤 통과 결과. Docker `gradle:8.10-jdk21`, H2, 2026-12-05. 수정 뒤에는 PostgreSQL 17에서도 통과.
