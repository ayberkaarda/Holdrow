package dev.holdrow.purchases;

import dev.holdrow.domain.PurchaseState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Seats that a customer pays for or has paid for.
 *
 * @param reason why it was not confirmed or did not stay so
 * @param totalMinor in the smallest unit of the currency
 * @param payBy when the seats are no longer kept for this purchase
 * @param tickets one for each seat if the purchase is confirmed, otherwise none
 */
public record Purchase(
        UUID id,
        UUID eventId,
        UUID holdId,
        PurchaseState state,
        @Nullable Reason reason,
        long totalMinor,
        String currency,
        Instant payBy,
        Instant createdAt,
        List<String> seats,
        List<Ticket> tickets) {

    /** Why there are no tickets. */
    public enum Reason {
        /** The provider refused the payment. The customer may try again while the seats are held. */
        DECLINED,
        /** Nobody knew in time whether the money was taken, so the payment was stopped. */
        TIME_IS_OVER,
        /** The money came after the hold had ended, and somebody else has one of the seats. */
        SEATS_ARE_GONE,
        CANCELLED_BY_CUSTOMER
    }

    public record Ticket(UUID id, String seat) {}
}
