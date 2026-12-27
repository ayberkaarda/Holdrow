package dev.holdrow.holds;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Seats that a customer keeps until a moment.
 *
 * @param now the clock that decides about {@code expiresAt}, so clients with a wrong clock can count down
 * @param totalMinor the price of all seats in the smallest unit of the currency
 */
public record Hold(
        UUID id,
        UUID eventId,
        State state,
        List<HeldSeat> seats,
        long totalMinor,
        String currency,
        Instant expiresAt,
        Instant now) {

    /** What became of a hold. */
    public enum State {
        /** Keeps the seats until it ends. */
        ACTIVE,
        /** Also keeps them until it ends. Meanwhile it cannot be released. */
        PAYING,
        /** The seats were sold. */
        COMPLETED,
        RELEASED,
        EXPIRED
    }

    public record HeldSeat(String id, String category, long amountMinor) {}
}
