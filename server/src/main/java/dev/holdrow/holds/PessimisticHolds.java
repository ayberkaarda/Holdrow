package dev.holdrow.holds;

import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Locks the rows of the seats, then looks at them. Whoever comes second waits until the first is done and then sees what
 * became of the seats.
 */
@Component
class PessimisticHolds implements HoldStrategy {

    private final SeatStock stock;

    PessimisticHolds(SeatStock stock) {
        this.stock = stock;
    }

    @Override
    public Attempt begin(String customer, UUID event, SortedSet<String> seats) {
        return this::take;
    }

    private SortedSet<String> take(Claim claim) {
        SortedSet<String> taken = new TreeSet<>(claim.seats());
        taken.removeAll(stock.lockAvailable(claim.event(), claim.seats()));
        if (taken.isEmpty()) {
            stock.hold(claim.event(), claim.hold(), claim.seats(), claim.until());
        }
        return taken;
    }
}
