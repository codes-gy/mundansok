package dev.codesgy.mundansok.member;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 키(이메일 · IP 등)마다 실패 횟수를 센다. 첫 실패부터 window 안에 maxFailures번 실패하면 그 window가 끝날 때까지 막는다.
 * 서버 메모리에만 두므로 재시작하면 초기화되고, 여러 대로 띄우면 서버마다 따로 센다 (ADR 0005)
 */
public class AttemptLimiter {

    /** 오래된 기록을 정리하기 시작하는 키 개수 */
    private static final int PRUNE_THRESHOLD = 10_000;

    private record Window(Instant start, int failures) {}

    private final int maxFailures;
    private final Duration window;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public AttemptLimiter(int maxFailures, Duration window, Clock clock) {
        this.maxFailures = maxFailures;
        this.window = window;
        this.clock = clock;
    }

    /** 막혀 있으면 남은 시간 */
    public Optional<Duration> blockedFor(String key) {
        Window current = windows.get(key);
        Instant now = clock.instant();
        if (current == null || current.failures() < maxFailures) return Optional.empty();
        Instant until = current.start().plus(window);
        return now.isBefore(until) ? Optional.of(Duration.between(now, until)) : Optional.empty();
    }

    public void recordFailure(String key) {
        Instant now = clock.instant();
        if (windows.size() > PRUNE_THRESHOLD) prune(now);
        windows.compute(key, (k, current) -> current == null || !now.isBefore(current.start().plus(window))
                ? new Window(now, 1)
                : new Window(current.start(), current.failures() + 1));
    }

    public void reset(String key) {
        windows.remove(key);
    }

    private void prune(Instant now) {
        windows.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().start().plus(window)));
    }
}
