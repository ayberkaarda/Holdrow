package dev.holdrow.holds;

import java.util.SortedSet;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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
    @Transactional(propagation = Propagation.MANDATORY)
    public SortedSet<String> take(Claim claim) {
        SortedSet<String> taken = new TreeSet<>(claim.seats());
        taken.removeAll(stock.lockAvailable(claim.event(), claim.seats()));
        if (taken.isEmpty()) {
            stock.hold(claim.event(), claim.hold(), claim.seats(), claim.until());
        }
        return taken;
    }
}
