package dev.holdrow.payments;

import dev.holdrow.domain.PaymentStatus;
import java.util.UUID;

/**
 * The company that moves the money. The ID of a payment comes from us, and each of these can be repeated with it: the
 * provider does it once. A failure of any kind means that nobody knows whether it was done.
 */
public interface PaymentProvider {

    /** Takes the money. */
    PaymentStatus pay(UUID payment, long amountMinor, String currency, String method);

    /** Makes sure that no money will be taken any more, unless it was already. The answer says which. */
    PaymentStatus cancel(UUID payment);

    /** Gives all of the money back. */
    PaymentStatus refund(UUID payment);
}
