# CI가 프론트엔드를 검사하지 않아 화면 코드가 깨져도 PR이 통과했다

## 문제(왜 중요했나)

- 이번 PR처럼 백엔드와 화면을 함께 바꾸는 변경(점검 결과 표시, 인증 만료 안내)이 많은데, CI는 `./gradlew test`만 돌렸다. 타입 오류 · lint 오류 · 빌드 실패가 있어도 PR이 초록색으로 통과했다.

## 분석

- 원인: `.github/workflows/ci.yml:9-18` (수정 전) — `test` 작업 하나(Java 21, `./gradlew test`)뿐.
- 대안: lint만 · `tsc --noEmit`만 · lint + `next build`. `next build`는 타입 검사와 페이지 생성까지 하므로 가장 넓게 잡는다.

## 조치

- `frontend` 작업 추가: Node 24, `npm ci` → `npm run lint` → `npm run build` (`working-directory: frontend`, npm 캐시).
- PR: `improve/phase2` 브랜치 PR, 커밋 "ci: 프론트엔드 lint · 빌드를 CI에 추가"

## 결과

| 지표 | 수정 전 | 수정 후 |
|---|---|---|
| PR에서 도는 프론트엔드 검사 | 없음 | lint · 타입 검사 · 빌드 |
| 로컬에서 같은 명령 | — | `npm run lint` 통과, `npm run build` 통과(아래 주의) |

측정 방법: 2026-12-05 로컬 Node 24.22.3에서 같은 명령 실행. GitHub Actions 실행 결과는 PR에서 확인해야 한다.

주의: 지금 쓰는 Next.js 16.4.3의 `next build`는 페이지 생성까지 마친 뒤 "알려진 보안 취약점이 있는 버전"이라는 안내를 내고 종료 코드 1로 끝나는 경우가 있었다(로컬 4회 중 2회는 종료 코드 1, 마지막 실행은 같은 안내를 경고로만 내고 종료 코드 0). CI의 새 환경에서도 매번 첫 실행으로 취급되면 `frontend` 작업이 실패할 수 있다. Next.js를 올리는 PR(#32, 16.4.6)이 따로 열려 있다(그 버전에서 안내가 사라지는지는 확인하지 않았다).
