package dev.holdrow.payments;

import dev.holdrow.domain.PaymentStatus;
import java.util.UUID;

/** Wants to know how payments end. Hears it at least once, and maybe several times. */
public interface PaymentResults {

    void ended(UUID payment, PaymentStatus status);
}
