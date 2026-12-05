package dev.codesgy.mundansok.member;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** 서버 메모리에 두는 시도 기록. 재시작하면 지워지고 서버마다 따로 센다 — 한 대로 운영할 때 쓴다 (기본) */
public class InMemoryAttemptStore implements AttemptStore {

    /** 오래된 기록을 정리하기 시작하는 키 개수 */
    private static final int PRUNE_THRESHOLD = 10_000;

    private record State(int attempts, Instant nextAllowedAt, Instant expiresAt) {}

    private final Clock clock;
    private final ConcurrentHashMap<String, State> states = new ConcurrentHashMap<>();

    public InMemoryAttemptStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Optional<Duration> tryAcquire(String key, AttemptPolicy policy) {
        Instant now = clock.instant();
        if (states.size() > PRUNE_THRESHOLD) states.values().removeIf(state -> !now.isBefore(state.expiresAt()));
        Duration[] blocked = new Duration[1];
        states.compute(key, (k, current) -> {
            State state = current == null || !now.isBefore(current.expiresAt()) ? null : current;
            if (state != null && now.isBefore(state.nextAllowedAt())) {
                blocked[0] = Duration.between(now, state.nextAllowedAt());
                return state;
            }
            int attempts = state == null ? 1 : state.attempts() + 1;
            Instant next = now.plus(policy.delayAfter(attempts));
            return new State(attempts, next, next.plus(policy.window()));
        });
        return Optional.ofNullable(blocked[0]);
    }

    @Override
    public void release(String key) {
        Instant now = clock.instant();
        states.computeIfPresent(key, (k, state) -> state.attempts() <= 1 ? null
                : new State(state.attempts() - 1, now, state.expiresAt()));
    }

    @Override
    public void reset(String key) {
        states.remove(key);
    }
}
