package dev.codesgy.mundansok.member;

import java.time.Clock;

class InMemoryAttemptStoreTest extends AttemptStoreContract {

    @Override
    AttemptStore newStore(Clock clock) {
        return new InMemoryAttemptStore(clock);
    }
}
