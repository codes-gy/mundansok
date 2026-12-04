# HTTPS 연결에 실패한 점검이 화면에 '문제 없음'으로 나왔다

## 문제(왜 중요했나)

- 점검 서비스가 "확인 못 함"을 "안전함"으로 보여 주면 사용자는 고치지 않는다. 443 포트가 막혔거나 점검 중 잠깐 연결이 끊긴 사이트에서 보안 헤더 · CORS · 민감 파일 세 점검이 "문제 없음: …"에 들어갔다.

## 분석

- 원인
  - `src/main/java/dev/codesgy/mundansok/check/SecurityHeaderCheck.java:42-43`, `CorsCheck.java:36-37` (수정 전) — `UncheckedIOException`이면 `List.of()`.
  - `src/main/java/dev/codesgy/mundansok/check/ExposedFileCheck.java:84-85` (수정 전) — 경로마다 연결 실패면 `continue`. 모두 실패하면 빈 목록.
  - `frontend/src/components/Report.tsx:27` — 결과가 하나도 없는 점검을 "문제 없음"으로 분류.
- 재현: `FakeHttpProbe.unreachable(url)`로 연결 실패를 만들고 각 점검의 `run`을 부르면 빈 목록이 나온다.
- 대안 비교: INFO 항목 · 점검별 상태 필드 · 점검 전체 FAILED · 화면 추론 → [ADR 0004](../adr/0004-unchecked-as-info-finding.md)
- 선택: 메일 점검 · `ScanRunner`의 선례와 같은 INFO "…확인하지 못함" 항목.

## 조치

- 세 점검이 연결 실패 때 INFO `보안 헤더를 확인하지 못함` · `CORS 설정을 확인하지 못함` · `민감 파일을 확인하지 못함`/`민감 파일 일부를 확인하지 못함`을 남긴다(근거에 URL · 경로).
- 화면: `checks.ts`에 `isUnchecked` 추가. `Report.tsx`가 "확인하지 못함: …" 줄을 따로 보여 주고, 감점 항목이 없을 때 제목을 "확인하지 못한 항목이 있어요"로 바꾼다.
- 테스트: `SecurityHeaderCheckTest` · `CorsCheckTest` · `ExposedFileCheckTest`에 4개 추가(기존 CORS 테스트의 "연결이 안 되면 알리지 않는다" 단언은 바뀐 동작에 맞게 나눴다).
- PR: `improve/phase2` 브랜치 PR, 커밋 "fix: 연결에 실패한 점검이 화면에 '문제 없음'으로 나오던 문제"

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| 연결 실패 시 세 점검의 결과 | 빈 목록(화면 "문제 없음") | INFO "…확인하지 못함" 1개(화면 "확인하지 못함") |
| 새 점검 테스트 4개 | 4개 실패(`Expected size: 1 but was: 0` 등) | 4개 통과 |
| 점수 | 변화 없음(INFO 감점 0) | 변화 없음 |

측정 방법: 2026-12-05 로컬 `./gradlew test --tests '*CheckTest'`(수정 전 · 후). 화면은 `npx tsc --noEmit` · `npm run lint` · `npm run build` 통과까지만 확인했고 브라우저에서 직접 보지는 않았다.
