-- 점검 결과 조회 토큰의 SHA-256(hex). 원문은 점검 요청 응답에서 한 번만 주고 저장하지 않는다.
-- 이 열이 생기기 전에 만든 점검은 NULL이라 조회할 수 없다 (docs/adr/0001-scan-result-access-token.md)
ALTER TABLE scan ADD COLUMN access_token_hash VARCHAR(64);
