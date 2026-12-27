package dev.holdrow.domain;

import java.time.Duration;

/**
 * So many requests in a second on average, and so many at once after a rest.
 *
 * <p>All that has to be stored for each client is one time: when all of its requests would be done if they were served
 * one after another at the average pace (generic cell rate algorithm).
 */
public record RateLimit(int perSecond, int atOnce) {

    private static final long MICROS = Duration.ofSeconds(1).toNanos() / 1_000;

    public RateLimit {
        if (perSecond < 1 || perSecond > MICROS || atOnce < 1) {
            throw new IllegalArgumentException("A limit needs positive numbers");
        }
    }

    /**
     * What to do with a request.
     *
     * @param doneAt the time to store, in microseconds
     * @param waitMicros how long to wait before the next attempt, or 0 if the request is allowed
     */
    public record Decision(long doneAt, long waitMicros) {
        public boolean isAllowed() {
            return waitMicros == 0;
        }
    }

    /** The average time between two requests. */
    public long paceMicros() {
        return MICROS / perSecond;
    }

    public Decision decide(long doneAt, long now) {
        long next = Math.max(doneAt, now) + paceMicros();
        long wait = next - now - atOnce * paceMicros();
        return wait > 0 ? new Decision(doneAt, wait) : new Decision(next, 0);
    }
}
