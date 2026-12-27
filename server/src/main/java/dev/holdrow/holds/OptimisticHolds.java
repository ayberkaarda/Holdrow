package dev.holdrow.holds;

import java.util.SortedSet;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Looks at the seats without a lock and refuses at once if somebody has one. Otherwise it expects that nobody else is
 * faster, and takes each seat on the condition that it is still free.
 *
 * <p>The state of the seat plays the part of the version number that is usual here. It says exactly what matters: a seat
 * that was held and given back in the meantime has another version, but is free all the same.
 */
@Component
class OptimisticHolds implements HoldStrategy {

    private final SeatStock stock;

    OptimisticHolds(SeatStock stock) {
        this.stock = stock;
    }

    @Override
    public Attempt begin(String customer, UUID event, SortedSet<String> seats) {
        SortedSet<String> taken = stock.taken(event, seats);
        return new Attempt() {
            @Override
            public SortedSet<String> taken() {
                return taken;
            }

            @Override
            public SortedSet<String> take(Claim claim) {
                return stock.holdIfFree(claim.event(), claim.hold(), claim.seats(), claim.until());
            }
        };
    }
}
