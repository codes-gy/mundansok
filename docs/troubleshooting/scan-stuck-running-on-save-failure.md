# 결과 저장에 실패한 점검이 서버를 다시 켤 때까지 RUNNING으로 남았다

## 문제(왜 중요했나)

- 화면은 점검이 DONE · FAILED가 될 때까지 결과를 폴링한다. 결과 저장에서 예외가 나면 점검이 RUNNING으로 남아, 사용자는 끝나지 않는 "점검 중"을 보고 브라우저는 계속 요청을 보냈다.

## 분석

- 원인
  - `src/main/java/dev/codesgy/mundansok/scan/ScanRunner.java:39-57` (수정 전) — `start` · 결과 저장 트랜잭션의 예외를 잡지 않는다. 결과 저장 트랜잭션이 롤백되면 상태는 직전의 RUNNING 그대로다. 예외는 스레드 풀로 올라가 로그만 남는다.
  - `src/main/java/dev/codesgy/mundansok/scan/ScanRecovery.java:38-40` — 정리는 `ApplicationReadyEvent`에 한 번만 돈다.
- 재현: `ScanRunnerFailureTest` — `save`에서 `DataAccessResourceFailureException`을 던지는 가짜 `FindingRepository`로 `ScanRunner.run` 호출 → 수정 전에는 예외가 테스트까지 올라오고 행은 RUNNING.
- 대안
  - 주기적으로 오래된 RUNNING을 정리하는 스케줄러: 다른 서버의 점검과 구분이 어렵고 `stale-after`(15분)만큼 늦다.
  - 실행 중 예외를 잡아 바로 FAILED (선택): 원인이 생긴 서버가 즉시 처리. DB 자체가 죽은 경우는 여전히 재시작 정리가 맡는다.

## 조치

- `ScanRunner.run`이 본문(`runChecks`)을 감싸 `RuntimeException`이면 새 트랜잭션에서 아직 끝나지 않은 점검을 `FAILED`(`점검 결과를 저장하지 못함 (<예외 이름>)`)로 바꾼다. 이것도 실패하면 로그를 남기고 재시작 정리에 맡긴다.
- 테스트 `ScanRunnerFailureTest` 추가.
- PR: `improve/phase2` 브랜치 PR, 커밋 "fix: 결과 저장에 실패한 점검이 재시작 전까지 RUNNING으로 남던 문제"

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| 결과 저장 실패 뒤 점검 상태 | RUNNING (예외가 밖으로 전파) | FAILED, `finished_at` 기록 |
| `ScanRunnerFailureTest` | 실패(`DataAccessResourceFailureException`) | 통과 |

측정 방법: 2026-12-05 로컬 `./gradlew test --tests '*ScanRunnerFailureTest'`(수정 전 · 후).
