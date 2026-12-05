package dev.codesgy.mundansok.member;

import java.time.Duration;

/**
 * 점진적 지연 규칙 (ADR 0009). freeAttempts번까지는 바로 시도할 수 있고, 그 뒤로는 시도할 때마다
 * baseDelay, 2·baseDelay, 4·baseDelay … (최대 maxDelay)를 기다려야 다음 시도를 받는다.
 * 마지막으로 받은 시도의 지연이 끝나고 window 동안 시도가 없으면 기록을 잊는다
 */
public record AttemptPolicy(int freeAttempts, Duration baseDelay, Duration maxDelay, Duration window) {

    /** n번째 시도를 받은 뒤 다음 시도까지 기다려야 하는 시간 */
    public Duration delayAfter(int attempts) {
        if (attempts < freeAttempts) return Duration.ZERO;
        int doublings = Math.min(attempts - freeAttempts, 30);
        long millis = baseDelay.toMillis() << doublings;
        return millis <= 0 || millis > maxDelay.toMillis() ? maxDelay : Duration.ofMillis(millis);
    }
}
