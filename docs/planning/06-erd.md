# 06. ERD

```mermaid
erDiagram
    DOMAIN ||--o{ SCAN : "점검"
    SCAN ||--o{ FINDING : "찾은 문제"
    MEMBER ||--o{ DOMAIN_OWNERSHIP : "등록 · 인증"
    DOMAIN ||--o{ DOMAIN_OWNERSHIP : "회원별 인증"
    MEMBER ||--o{ PASSWORD_RESET_TOKEN : "재설정"
    MEMBER ||--o{ EMAIL_VERIFICATION_TOKEN : "가입 확인"
    MEMBER |o--o{ SCAN : "요청"
    SCAN ||--o{ SCAN_ALERT : "알림"
    MEMBER ||--o{ SCAN_ALERT : "받는 사람"
    MEMBER {
        bigint id PK
        varchar email UK "소문자"
        varchar password_hash "{bcrypt}$2a$10$..."
        timestamptz created_at
        timestamptz password_changed_at
        timestamptz email_verified_at "null이면 이메일 확인 전(V4)"
    }
    DOMAIN_OWNERSHIP {
        bigint id PK
        bigint domain_id FK "UK(domain_id, member_id)"
        bigint member_id FK
        varchar verification_token "회원별 TXT 인증 값"
        timestamptz verified_at "null이면 미인증, 24시간 유효"
        boolean weekly_scan "매주 자동 점검과 메일 알림, 기본 false(V5)"
        timestamptz created_at
    }
    PASSWORD_RESET_TOKEN {
        bigint id PK
        bigint member_id FK
        varchar token_hash UK "SHA-256"
        timestamptz expires_at "30분"
        timestamptz used_at "한 번만 사용"
        timestamptz created_at
    }
    EMAIL_VERIFICATION_TOKEN {
        bigint id PK
        bigint member_id FK
        varchar token_hash UK "SHA-256"
        timestamptz expires_at "24시간"
        timestamptz used_at "한 번만 사용"
        timestamptz created_at
    }
    DOMAIN {
        bigint id PK
        varchar name UK "정규화한 호스트 이름"
        timestamptz next_auto_scan_at "다음 자동 점검, 켠 회원이 없으면 null(V5)"
        timestamptz created_at
    }
    SCAN {
        bigint id PK
        bigint domain_id FK
        varchar status "QUEUED RUNNING DONE FAILED"
        int score "0~100"
        varchar error "실패 사유"
        timestamptz created_at
        timestamptz finished_at
        varchar access_token_hash "공유 링크 토큰 SHA-256, null이면 토큰으로 조회 불가"
        boolean scheduled "자동 점검이면 true(V5)"
        timestamptz alert_checked_at "알릴 것이 있는지 따진 시각(V5)"
        bigint requested_by FK "요청한 회원, V3 전 점검 · 탈퇴한 회원은 null(ADR 0008)"
    }
    SCAN_ALERT {
        bigint id PK
        bigint scan_id FK "UK(scan_id, member_id)"
        bigint member_id FK
        varchar status "PENDING SENDING SENT SKIPPED FAILED"
        int attempts "최대 5"
        timestamptz next_attempt_at
        varchar unsubscribe_token_hash UK "수신 거부 토큰 SHA-256"
        timestamptz created_at
        timestamptz sent_at
    }
    FINDING {
        bigint id PK
        bigint scan_id FK
        varchar check_id "tls, security-headers ..."
        varchar severity "HIGH MEDIUM LOW INFO"
        varchar title
        varchar detail "근거 요약 (비밀 값 제외)"
        varchar recommendation "고치는 방법"
    }
```

## 인덱스
| 인덱스 | 쓰임 |
|---|---|
| `domain(name)` UNIQUE | 같은 도메인은 한 행 (점검 기록 · 쿨다운 · 행 잠금을 도메인 단위로) |
| `domain_ownership(domain_id, member_id)` UNIQUE | 같은 회원 재등록 시 기존 인증 값 반환 |
| `domain_ownership(member_id, created_at)` | 내 도메인 목록 |
| `member(email)` UNIQUE · `password_reset_token(token_hash)` UNIQUE · `email_verification_token(token_hash)` UNIQUE | 로그인 · 재설정 · 이메일 확인 토큰 찾기 |
| `scan(domain_id, created_at DESC)` | 10분 제한 확인(도메인별 최근 점검 1건), 점검 이력 |
| `finding(scan_id)` | 결과 조회 |
| `domain(next_auto_scan_at)` | 자동 점검할 때가 된 도메인 |
| `scan(scheduled, status, alert_checked_at)` | 알림을 따지지 않은 자동 점검 |
| `scan_alert(status, next_attempt_at)`, `scan_alert(member_id)` | 보낼 차례인 알림, 탈퇴할 때 삭제 |

회원 테이블은 `V3__member.sql`에서 추가했다. 기존 데이터 처리(예전 도메인 인증 · 조회 토큰 무효화)는 [ADR 0006](../adr/0006-per-member-domain-ownership.md).

## 3단계 추가 예정
- `team`, `team_member` — 팀(조직) 단위 도메인 관리 (FR-12 중 남은 부분. 지금은 회원마다 각자 인증해 같은 도메인을 함께 본다)
- `domain.team_id` FK
