# 같은 도메인을 동시에 등록하면 500이 났다

## 문제(왜 중요했나)

- 등록 API는 "같은 도메인이면 기존 도메인과 값을 그대로 돌려준다"(FR-02)는 약속이다. 그런데 같은 이름이 동시에 들어오면 일부 요청이 Problem Details 없이 500을 받았다. 화면은 등록 실패로 보고, 로그에는 처리하지 않은 예외가 남는다.

## 분석

- 원인
  - `src/main/java/dev/codesgy/mundansok/domain/DomainService.java:31` (수정 전) — 한 트랜잭션에서 `findByName` 뒤 `save`. 두 요청이 모두 "없음"을 보고 저장하면 `domain.name` 유니크 제약에 걸린다.
  - `src/main/java/dev/codesgy/mundansok/api/ApiExceptionHandler.java:14-22` (수정 전) — `DataIntegrityViolationException` 처리기가 없다.
- 재현: `DomainRegistrationConcurrencyTest` — 16개 스레드가 같은 이름으로 동시에 `POST /api/domains`.
- 대안
  - 같은 트랜잭션에서 예외를 잡고 다시 조회: 실패한 flush 뒤 영속성 컨텍스트 · (PostgreSQL) 트랜잭션이 망가져 다시 조회할 수 없다.
  - `INSERT ... ON CONFLICT DO NOTHING` 네이티브 쿼리: H2 호환 모드 차이, JPA 밖 코드.
  - 예외 처리기만 추가(409): 500은 없어지지만 정상 요청이 실패한다.
- 선택: 바깥 트랜잭션을 없애고 `saveAndFlush`(자기 트랜잭션)를 시도, 유니크 위반이면 새 트랜잭션에서 다시 조회. 그래도 남는 `DataIntegrityViolationException`은 409 Problem Details로.

## 조치

- `DomainService.register`: `@Transactional` 제거, `saveAndFlush` + `DataIntegrityViolationException` 시 `findByName`.
- `ApiExceptionHandler`: `DataIntegrityViolationException` → `409 CONFLICT`.
- 테스트 `DomainRegistrationConcurrencyTest`(3회 반복) 추가.
- PR: `improve/phase2` 브랜치 PR, 커밋 "fix: 같은 도메인을 동시에 등록하면 500이 나던 문제"

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| 16개 동시 등록 중 500 (H2, 3회) | 9 · 7 · 9 | 0 · 0 · 0 |
| 16개 동시 등록 중 500 (PostgreSQL 17, 3회) | 9 · 8 · 9 | 0 · 0 · 0 |
| 나머지 응답 | 201(같은 id) | 16개 모두 201, 같은 id |

측정 방법: 2026-12-05 로컬. 수정 전은 1차 브랜치 코드에 새 테스트만 얹어 실행. MockMvc에서 처리하지 않은 예외는 `ServletException`으로 나오고, 실제 서버에서는 500이 된다(테스트는 이것을 500으로 센다). PostgreSQL은 로컬 Docker `postgres:17-alpine`.
