package dev.codesgy.mundansok.member;

import java.time.Duration;
import java.util.Optional;

/**
 * 키(이메일 · IP 등)별 시도 기록. 메모리(서버 한 대)와 Redis(여러 대가 공유) 구현이 같은 규칙(AttemptPolicy)을 따른다 (ADR 0009)
 */
public interface AttemptStore {

    /**
     * 지금 시도할 수 있으면 이번 시도를 세고 빈 값을, 기다려야 하면 남은 시간을 돌려준다.
     * 확인과 세기를 원자적으로 한다 — 동시에 들어온 요청이 함께 확인을 통과하지 못한다(4차 리뷰에서 찾은 경쟁 상태)
     */
    Optional<Duration> tryAcquire(String key, AttemptPolicy policy);

    /** 미리 센 시도 하나를 되돌리고 지연을 푼다 (비밀번호가 맞았거나, 다른 제한에 걸려 실제로 시도하지 않은 경우) */
    void release(String key);

    /** 기록을 지운다 */
    void reset(String key);
}
