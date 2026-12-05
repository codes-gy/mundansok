# 같은 도메인에 동시에 점검을 요청하면 쿨다운을 모두 통과해 점검이 여러 번 나갔다

## 문제(왜 중요했나)

- "같은 도메인은 10분에 한 번"은 점검 대상 서버 부하를 줄이고 스캐너가 남의 서버를 두드리는 도구가 되지 않게 하는 약속이다(SECURITY.md, 리스크 표).
- 그런데 동시에 들어온 요청은 모두 쿨다운을 통과했다. 화면에서 버튼을 여러 번 누르거나, 스크립트로 같은 도메인을 동시에 부르면 같은 대상에 점검(요청 10여 개씩)이 여러 번 나갔다.

## 분석

- 원인: `src/main/java/dev/codesgy/mundansok/scan/ScanService.java:62-70` (수정 전) — `findFirstByDomainIdOrderByCreatedAtDesc`로 최근 점검을 보고, 쿨다운이 지났으면 `scans.save`. 두 단계 사이에 잠금 · 유니크 제약이 없다. READ COMMITTED에서 동시 트랜잭션은 서로의 아직 커밋 안 된 점검을 보지 못한다.
- 재현: `ScanConcurrencyTest` — 인증된 도메인 하나에 16개 스레드가 `CountDownLatch`로 동시에 `ScanService.request`를 부르고, 만들어진 `scan` 행 수를 센다.
- 대안 비교: 도메인 행 비관적 락 · 유니크 제약 · 낙관적 락 · JVM 락 · SERIALIZABLE → [ADR 0002](../adr/0002-serialize-scan-requests-with-domain-row-lock.md)
- 선택: 도메인 행 `PESSIMISTIC_WRITE`. 스키마 변경 없이 여러 서버에서도 DB가 직렬화한다.

## 조치

- `DomainRepository.findByIdForUpdate`(`@Lock(PESSIMISTIC_WRITE)`), `DomainService.getForUpdate` 추가.
- `ScanService.request`가 `domains.get` 대신 `domains.getForUpdate`로 시작한다.
- 테스트 `ScanConcurrencyTest`(3회 반복) 추가.
- 같은 컨텍스트를 쓰는 `ScanRejectionTest`가 이 테스트 뒤에 돌면, 이미 떠 있는 풀 스레드 때문에 "스레드 4 + 대기열 100" 채우기가 거절되는 테스트 경쟁이 드러났다(`pool size = 4, active threads = 1, queued tasks = 100`). 스레드 4개가 작업을 잡은 것을 확인한 뒤 대기열을 채우게 테스트를 고쳤다(제품 코드 변경 없음).
- PR: `improve/phase2` 브랜치 PR, 커밋 "fix: 같은 도메인 동시 점검 요청이 쿨다운을 함께 통과하던 문제"

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| 16개 동시 요청에서 만들어진 점검 수 (H2, 3회) | 10 · 10 · 6 | 1 · 1 · 1 |
| 16개 동시 요청에서 만들어진 점검 수 (PostgreSQL 17, 3회) | 10 · 6 · 6 | 1 · 1 · 1 |
| 나머지 요청의 응답 | 대부분 202 | 모두 `429 SCAN_COOLDOWN` |

측정 방법: 2026-12-05 로컬(Windows 11, JDK 21 toolchain, Gradle wrapper 9.8.2). 수정 전은 1차 브랜치(`improve/high-findings-docs`) 코드에 새 테스트만 얹어 `./gradlew test --tests '*ScanConcurrencyTest'`를 돌린 실패 메시지(`expected: 1 but was: 10`). PostgreSQL은 로컬 Docker `postgres:17-alpine` 컨테이너에 `DATABASE_URL`로 연결해 같은 테스트를 돌렸다. 잠금 대기로 늘어난 응답 시간은 미측정.
