package dev.holdrow.holds;

import dev.holdrow.holds.Hold.State;
import dev.holdrow.web.ApiException;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** What a purchase does with the seats of a hold, always as a part of its own transaction. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class HeldSeats {

    private final HoldStore holds;
    private final SeatStock stock;
    private final HoldStrategy strategy;

    HeldSeats(HoldStore holds, SeatStock stock, HoldStrategy strategy) {
        this.holds = holds;
        this.stock = stock;
        this.strategy = strategy;
    }

    /** Waits for others who change this hold of the customer. */
    public Hold lock(String customer, UUID hold) {
        holds.lock(hold);
        return holds.find(customer, hold).orElseThrow(() -> ApiException.notFound("hold", hold));
    }

    /** From now on the customer cannot release the hold. It still ends at the same time. The hold must be locked. */
    public void startPaying(Hold hold) {
        if (hold.state() != State.ACTIVE || !holds.startPaying(hold.id())) {
            throw new ApiException(HttpStatus.CONFLICT, "hold_ended", "The seats are not held any more.");
        }
    }

    /** The customer can try again until the hold ends. */
    public void stopPaying(UUID hold) {
        holds.lock(hold);
        holds.stopPaying(hold);
    }

    /**
     * Sells the seats, also a little after the end of the hold: whoever has paid gets them if they are still there.
     *
     * @return false if somebody else has one of them, and then none is sold
     */
    public boolean sell(UUID hold) {
        holds.lock(hold);
        SortedSet<String> seats = new TreeSet<>(holds.seats(hold));
        UUID event = holds.event(hold);
        if (!stock.lockAvailableTo(Optional.of(hold), event, seats).containsAll(seats)) {
            holds.stopPaying(hold);
            return false;
        }
        stock.sell(event, hold, seats);
        holds.complete(hold);
        return true;
    }

    /** Makes sold seats available again. Their tickets must not be valid any more. */
    public void giveBack(UUID hold) {
        stock.giveBack(hold);
        UUID event = holds.event(hold);
        List<String> seats = holds.seats(hold);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                strategy.givenBack(event, seats);
            }
        });
    }
}
