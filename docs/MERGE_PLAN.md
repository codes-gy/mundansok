# merge 계획 (2026-12-05 기준)

열린 PR을 어떤 순서로 merge하면 충돌이 가장 적은지, 충돌이 나면 어떻게 푸는지, 배포 전에 무엇을 설정해야 하는지 적어요.
아래 내용은 임시 브랜치에서 `git merge`와 `git cherry-pick`을 실제로 돌려 본 결과예요(push하지 않음). 다른 사람의 PR 브랜치는 건드리지 않았어요.

## 1. 권장 순서

| 순서 | PR | 내용 | 시험 merge 결과 |
|---|---|---|---|
| 1 | #34 `improve/high-findings-docs` | 결과 조회 토큰, 보안과 문서 보강 | develop에 충돌 없음 |
| 2 | #35 `improve/phase2` | 점검 요청 경쟁, 소유 인증 만료, CI 프론트엔드 | 충돌 없음(#34 위에 쌓임) |
| 3 | #36 `improve/phase3` | 회원 기능(FR-12), 회원별 소유 인증 | 충돌 없음(#35 위에 쌓임) |
| 4 | phase4 PR `improve/phase4` | 메일 발송, 가입 이메일 확인, 탈퇴, Redis 세션, 점진적 지연, 보안 자동화 | #36 위에 쌓임 |
| 5 | #32 `chore/npm-audit-2026-11` | next 16.4.6, typescript-eslint 8.74.0 | 1~3 위에 **충돌 없음**(`frontend/package.json`은 자동 merge) |
| 6 | #31 dependabot (minimatch, typescript-eslint) | lock 파일만 바뀜 | #32 다음에 충돌 없음. 다만 #32가 같은 패키지를 올리므로 merge 전에 Dependabot에 rebase를 맡기거나 닫아도 돼요 |
| — | #30 dependabot (next 16.4.5) | next 16.4.3 → 16.4.5 | #32 다음에 `frontend/package.json`, `package-lock.json` **충돌**. #32(16.4.6)가 더 새 버전이라 **닫는 것을 권장**해요 |
| 7 | #29 `chore/dependabot` | `.github/dependabot.yml` | 1~3 위에 충돌 없음. phase4 PR도 같은 파일을 추가하므로, phase4를 먼저 merge하면 **같은 경로 add/add 충돌**이 나요. 둘 중 하나만 남기세요(4절) |
| 8 | #23 `docs/gy/personal-project-label` | 개인 프로젝트 표기 | `README.md` 충돌(첫 줄 한 줄 요약). 해결: 우리 README 첫 줄을 유지하고 그 아래에 `> 개인 프로젝트 · 진행 중`을 추가 |
| — | #28 `fix/advancement-2026-11` | SSRF 리바인딩, 소유자 토큰, UUID id, 원자적 쿨다운, IP별 요청 제한 | **그대로 merge 불가**. 2절 참고 |
| — | #33 `docs/agent-domain-docs` | 용어집, ADR, CLAUDE.md (#28 위에 쌓임) | #28에 달려 있어 #28 정리 뒤 다시 쌓아야 해요. 3절 참고 |

Next.js 업그레이드는 #32에 맡기고 우리 PR에서는 버전을 올리지 않았어요(4차 과제 지시).
#36 작성 당시 `next build`가 16.4.3 보안 권고 안내 때문에 첫 실행에서 실패한 적이 있는데, #32를 merge하면 사라질 것으로 보여요(확인 필요).

## 2. #28(fix/advancement-2026-11)과의 충돌

#28은 우리 스택(#34~#36)과 **같은 문제(결과 IDOR, 소유권, 쿨다운 경쟁)를 다른 설계로** 풀었어요.

| 주제 | 우리 스택 | #28 |
|---|---|---|
| 소유권 | 회원 계정 + 회원별 TXT 값(ADR 0005, 0006) | 등록마다 Bearer 소유자 토큰(`domain_claim`) |
| 결과 조회 | 인증한 회원 또는 공유 링크 토큰(ADR 0001, 0006) | 등록 토큰 + UUID id |
| 쿨다운 경쟁 | 도메인 행 잠금(ADR 0002) | 조건부 UPDATE 한 문장 |
| DB | `V2__scan_access_token.sql`, `V3__member.sql` | `V2__owner_token_and_public_ids.sql` |

- 1~3 위에 merge하면 **충돌 파일 21개**가 나와요: `README.md`, `docs/planning/06-erd.md`, `07-api-spec.md`, 화면 5개(`DomainForm`, `Report`, `ScanView`, `VerifyView`, `lib/api.ts`), 백엔드 8개(`ApiExceptionHandler`, `DomainController`, `ScanController`, `Domain`, `DomainRepository`, `DomainService`, `Scan`, `ScanService`), 테스트 5개.
- **Flyway 버전이 겹쳐요**: 두 쪽 모두 `V2__*`예요. 둘 다 들어가면 Flyway가 "같은 버전 마이그레이션이 둘"이라며 시작하지 않아요.
- 권장 해결: #28을 통째로 merge하지 말고 나눠서 옮기세요.
  1. **SSRF 커밋 `87d6b15`(DNS 리바인딩 차단, 내부 주소 대역 보강, `net/` 패키지만 수정)**: 1~3 + #32 위에 `git cherry-pick 87d6b15`를 하면 **충돌 없이 적용**돼요. 그 상태에서 `./gradlew test`(H2)는 **159개 통과, 실패 0**이었어요(우리 126개 + #28의 `net/` 테스트). 우리 스택에는 이 수정이 없으므로 **꼭 옮겨야 하는 부분**이에요.
  2. 소유자 토큰, `domain_claim`, UUID id, `V2__owner_token_and_public_ids.sql`: 회원 기반 소유권(ADR 0006)으로 대체됐으니 옮기지 않아요.
  3. IP별 요청 제한(`ratelimit/` 패키지, 등록 · 인증 · 점검에 토큰 버킷): 우리 스택에는 로그인 · 재설정에만 IP 제한이 있어요. 필요하면 별도 PR로 옮기되, 여러 대 운영(phase4 Redis) 기준으로 저장소를 다시 정해야 해요.
- (2026-12-26) 1번의 SSRF 커밋은 보강해서 따로 옮겼어요([ADR 0010](adr/0010-connect-only-to-vetted-ip.md)). #28에는 이제 옮길 `net/` 변경이 없어요.
- 위 처리가 끝나면 #28은 "SSRF는 옮겼고 나머지는 ADR 0006으로 대체됨"이라고 적고 닫는 것을 권장해요.

## 3. ADR 번호

- 우리 스택의 ADR: 0001~0006(#34~#36), phase4는 0007부터 써요.
- #33은 `0001-vetted-ip-raw-socket-http.md`, `0002-owner-token-per-claim-instead-of-accounts.md`, `0003-scans-run-in-memory-pool-after-commit.md`를 추가해서 **번호가 겹쳐요**(파일 이름이 달라 git 충돌은 안 나지만 번호가 중복돼요).
- 우리 쪽 번호는 이미 여러 문서와 README 표에서 링크하고 있어서 바꾸지 않아요. #33을 다시 쌓을 때 **우리 마지막 번호 다음으로 번호를 바꾸고**, 0002(소유자 토큰)는 "대체됨 → ADR 0006" 상태로 두거나 빼는 것을 권장해요.

## 4. 같은 파일을 추가하는 PR

- `.github/dependabot.yml`: #29와 phase4 PR이 모두 추가해요. phase4 쪽은 gradle, npm(frontend), github-actions를 주 1회, 열린 PR 5개까지로 둬요. #29를 먼저 merge하면 phase4에서 #29 내용을 기준으로 맞추고, phase4를 먼저 merge하면 #29를 닫으세요.

## 5. 배포 전 설정

| 설정 | 언제 필요 | 값 |
|---|---|---|
| `SESSION_COOKIE_SECURE=true` | HTTPS로 서비스할 때(#36) | 로컬 http 개발만 false |
| `PASSWORD_RESET_LINK_BASE_URL` | 재설정 메일 링크(#36) | 화면 주소. 예: `https://<서비스 주소>` |
| `PASSWORD_RESET_LOG_LINK` | 운영에서는 **반드시 false**(#36) | 기본 false |
| `server.forward-headers-strategy: native` | 로그인 IP 제한(#36) | 앞단 프록시가 사설 · 루프백 대역이 아니면 `server.tomcat.remoteip.internal-proxies`를 맞춰야 해요 |
| 메일(SMTP), Redis 세션 | phase4 | phase4 PR 본문과 README의 설정 표 참고 |
| DB 마이그레이션 | #34 V2, #36 V3 | V3에서 예전 소유 인증과 결과 링크가 무효가 돼요. 사용자는 가입한 뒤 새 TXT 값으로 다시 인증해야 해요 |

## 시험 결과

- 1~3을 develop에 차례로 merge: 충돌 없음.
- 1~3 + #32: 충돌 없음. 이어서 #29 → #31 순서로도 충돌 없음. #30과 #23은 위 표대로 충돌.
- 1~3(4차 리뷰 수정 포함) + #32 + #28의 `87d6b15` cherry-pick: 충돌 없음. `./gradlew test`(Docker `gradle:8.10-jdk21`, H2) 159개 통과, 실패 0.
