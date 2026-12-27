package dev.holdrow.line;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Where a customer is in the line for an event.
 *
 * @param position 1 for the next one to go in, only while waiting
 * @param waitSeconds about how long it takes, only while waiting. Longer if the sale has not opened yet
 * @param perMinute how many people go in every minute
 * @param pass to be sent as {@code Holdrow-Pass} when holding seats, only after going in
 * @param passExpiresAt when the pass is of no use any more
 */
public record Place(
        UUID eventId,
        State state,
        @Nullable Integer position,
        @Nullable Long waitSeconds,
        int perMinute,
        @Nullable String pass,
        @Nullable Instant passExpiresAt) {

    public enum State {
        WAITING,
        /** The customer has a pass. */
        ADMITTED,
        /** The pass has expired. Joining again gives a place at the end. */
        EXPIRED,
        /** Joining again gives a place at the end. */
        LEFT
    }
}
