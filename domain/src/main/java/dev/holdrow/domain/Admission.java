package dev.holdrow.domain;

import java.time.Duration;
import java.time.Instant;

/** Lets people from a line in at a steady pace, however often and by whomever it is asked. */
public record Admission(int perMinute) {

    /**
     * What was not used until now is lost after this time. Without a limit, all that did not happen while nobody was in
     * the line, or while the service stood still, would happen at once.
     */
    static final Duration CATCH_UP = Duration.ofSeconds(2);

    private static final long MINUTE = Duration.ofMinutes(1).toNanos();

    public Admission {
        if (perMinute < 1) {
            throw new IllegalArgumentException("Somebody has to get in");
        }
    }

    /**
     * What happens now.
     *
     * @param nextAt when the person after them may go in
     */
    public record Step(int people, Instant nextAt) {}

    /**
     * How many go in now.
     *
     * @param nextAt when the next person may go in
     * @param waiting how many are in the line
     */
    public Step at(Instant now, Instant nextAt, int waiting) {
        Instant from = nextAt.isBefore(now.minus(CATCH_UP)) ? now.minus(CATCH_UP) : nextAt;
        if (from.isAfter(now)) {
            return new Step(0, nextAt);
        }
        long pace = MINUTE / perMinute;
        long possible = Duration.between(from, now).toNanos() / pace + 1;
        int people = (int) Math.min(possible, waiting);
        return new Step(people, from.plusNanos(people * pace));
    }

    /** About how long somebody waits who is at this position, where 1 is the next one. */
    public Duration waitAt(int position) {
        return Duration.ofNanos(MINUTE / perMinute).multipliedBy(position);
    }
}
