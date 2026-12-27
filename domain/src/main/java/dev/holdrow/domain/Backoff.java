package dev.holdrow.domain;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * How long to wait before the next attempt: twice as long each time, up to a limit. Half of it is random, so that
 * everything that failed together does not come back together.
 */
public record Backoff(Duration first, Duration most) {

    /**
     * How long to wait.
     *
     * @param attempts how many there were, at least 1
     */
    public Duration after(int attempts, RandomGenerator random) {
        int doublings = Math.min(attempts - 1, 30);
        long millis = Math.min(first.toMillis() << doublings, most.toMillis());
        return Duration.ofMillis(millis / 2 + random.nextLong(millis / 2 + 1));
    }
}
