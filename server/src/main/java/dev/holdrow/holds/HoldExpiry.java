package dev.holdrow.holds;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.IntSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Tidies up after holds whose time is over. Nobody waits for this: from its last moment on a hold keeps nothing, and the
 * next customer can have the seats.
 */
@Component
public class HoldExpiry {

    private static final Logger LOG = LoggerFactory.getLogger(HoldExpiry.class);
    private static final int BATCH = 500;

    private final HoldStore holds;
    private final SeatStock stock;
    private final Counter expired;

    HoldExpiry(HoldStore holds, SeatStock stock, MeterRegistry metrics) {
        this.holds = holds;
        this.stock = stock;
        this.expired = Counter.builder("holdrow.holds.expired")
                .description(
                        "Holds that the regular run marked as expired. A new hold of the same customer can be faster")
                .register(metrics);
    }

    @Scheduled(fixedDelayString = "${holdrow.holds.expiry-interval}")
    public void run() {
        try {
            all(() -> stock.releaseExpired(BATCH));
            expired.increment(all(() -> holds.expire(BATCH)));
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not tidy up expired holds, will try again: {}", e.getMessage());
        }
    }

    private static int all(IntSupplier batch) {
        int all = 0;
        int one;
        do {
            one = batch.getAsInt();
            all += one;
        } while (one == BATCH);
        return all;
    }
}
