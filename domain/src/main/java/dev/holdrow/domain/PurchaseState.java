package dev.holdrow.domain;

import java.util.Set;

/**
 * Where the purchase of held seats is. Money and seats belong to different systems that cannot change in one step, so
 * each state says what still has to be done. It is stored before anything is done, and doing it twice is harmless.
 *
 * <pre>
 * PAYING ──────────► CONFIRMED ──► REFUNDING ──► REFUNDED
 *   │  └► FAILED        ▲              ▲
 *   ▼        ▲          │              │
 * CANCELLING ┴──────────┴──────────────┘
 * </pre>
 */
public enum PurchaseState {
    /** Ask the provider to take the money, until it says how that ended or the time is over. */
    PAYING,
    /** The time is over and nobody knows whether money was taken. Make the provider decide. */
    CANCELLING,
    /** Money was taken, but there are no seats for it or no more. Give it back. */
    REFUNDING,
    /** Paid, and the customer has the tickets. */
    CONFIRMED,
    /** No money was taken and there are no tickets. */
    FAILED,
    /** The money was given back and there are no tickets. */
    REFUNDED;

    private static final Set<PurchaseState> UNFINISHED = Set.of(PAYING, CANCELLING, REFUNDING);

    /** Whether something still has to be done, no matter what happens to the program meanwhile. */
    public boolean isUnfinished() {
        return UNFINISHED.contains(this);
    }

    /** What follows from an answer of the provider. */
    public enum Consequence {
        /** Nothing new. Answers can come twice, late and in any order. */
        NOTHING,
        /** Hand over the seats, or give the money back if somebody else has one of them by now. */
        SELL_OR_REFUND,
        /** No money was taken. The seats stay held if there is time left. */
        FAIL,
        /** Money was taken after all. There are no seats for it. */
        REFUND,
        /** The money is back. */
        CLOSE
    }

    public Consequence after(PaymentStatus status) {
        return switch (this) {
            case PAYING, CANCELLING ->
                switch (status) {
                    case PENDING -> Consequence.NOTHING;
                    case SUCCEEDED -> Consequence.SELL_OR_REFUND;
                    case DECLINED, CANCELLED, REFUNDED -> Consequence.FAIL;
                };
            // The provider should not take money after it said no. If it does, nobody may lose it.
            case FAILED -> status == PaymentStatus.SUCCEEDED ? Consequence.REFUND : Consequence.NOTHING;
            // Money was taken, so an old "no" that comes late does not end this.
            case REFUNDING -> status == PaymentStatus.REFUNDED ? Consequence.CLOSE : Consequence.NOTHING;
            case CONFIRMED, REFUNDED -> Consequence.NOTHING;
        };
    }
}
