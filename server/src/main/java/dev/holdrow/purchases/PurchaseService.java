package dev.holdrow.purchases;

import dev.holdrow.domain.PaymentStatus;
import dev.holdrow.domain.PurchaseState;
import dev.holdrow.domain.PurchaseState.Consequence;
import dev.holdrow.holds.HeldSeats;
import dev.holdrow.holds.Hold;
import dev.holdrow.payments.PaymentResults;
import dev.holdrow.purchases.Purchase.Reason;
import dev.holdrow.purchases.PurchaseStore.Task;
import dev.holdrow.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Every step of a purchase, each in one transaction (docs/adr/0004). Rows are always locked in the same order: the
 * purchase, its hold, the seats.
 */
@Service
class PurchaseService implements PaymentResults {

    private static final Logger LOG = LoggerFactory.getLogger(PurchaseService.class);

    /** @param isNew false if the hold was being paid for already */
    record Started(Purchase purchase, boolean isNew) {}

    private final PurchaseStore purchases;
    private final HeldSeats seats;
    private final Map<PurchaseState, Counter> entered = new EnumMap<>(PurchaseState.class);

    PurchaseService(PurchaseStore purchases, HeldSeats seats, MeterRegistry metrics) {
        this.purchases = purchases;
        this.seats = seats;
        for (PurchaseState state : PurchaseState.values()) {
            entered.put(
                    state,
                    Counter.builder("holdrow.purchases")
                            .description("Purchases that came into a state")
                            .tag("state", state.name())
                            .register(metrics));
        }
    }

    /** Begins to pay for a hold. Asking again gives the same purchase, unless the first payment was refused. */
    @Transactional
    public Started start(String customer, UUID holdId, String method) {
        Hold hold = seats.lock(customer, holdId);
        Optional<Purchase> known = purchases.ofHold(customer, holdId);
        if (known.isPresent()) {
            return new Started(known.get(), false);
        }
        seats.startPaying(hold);
        UUID id = purchases.add(customer, hold, method);
        count(PurchaseState.PAYING);
        return new Started(purchases.find(customer, id).orElseThrow(), true);
    }

    @Transactional(readOnly = true)
    public Purchase find(String customer, UUID purchase) {
        return purchases.find(customer, purchase).orElseThrow(() -> ApiException.notFound("purchase", purchase));
    }

    @Transactional(readOnly = true)
    public List<Purchase> latest(String customer, int limit) {
        return purchases.latest(customer, limit);
    }

    /** Gives tickets back, as long as the doors are closed. Doing it again changes nothing. */
    @Transactional
    public Purchase cancel(String customer, UUID id) {
        find(customer, id);
        Task task = purchases.lock(id).orElseThrow();
        if (task.state() == PurchaseState.CONFIRMED) {
            if (task.doorsAreOpen()) {
                throw new ApiException(HttpStatus.CONFLICT, "too_late", "The doors are open. Tickets stay valid.");
            }
            purchases.voidTickets(id);
            seats.giveBack(task.hold());
            change(id, PurchaseState.REFUNDING, Reason.CANCELLED_BY_CUSTOMER);
        } else if (task.state() != PurchaseState.REFUNDING && task.state() != PurchaseState.REFUNDED) {
            throw new ApiException(HttpStatus.CONFLICT, "not_confirmed", "Only confirmed purchases can be cancelled.");
        }
        return find(customer, id);
    }

    /** The hold has ended and nobody knows how the payment did. Returns false if that has changed. */
    @Transactional
    public boolean stopWaiting(UUID id) {
        Task task = purchases.lock(id).orElseThrow();
        if (task.state() != PurchaseState.PAYING) {
            return false;
        }
        change(id, PurchaseState.CANCELLING, Reason.TIME_IS_OVER);
        return true;
    }

    /** Does what follows from an answer of the provider, whoever brings it and however often. */
    @Override
    @Transactional
    public void ended(UUID id, PaymentStatus status) {
        Optional<Task> found = purchases.lock(id);
        if (found.isEmpty()) {
            LOG.warn("The payment provider told about a payment that nobody knows: {}", id);
            return;
        }
        Task task = found.get();
        Consequence consequence = task.state().after(status);
        switch (consequence) {
            case NOTHING -> {}
            case SELL_OR_REFUND -> {
                if (task.isLate() && task.doorsAreOpen()) {
                    // Nobody can use or return these tickets any more.
                    seats.stopPaying(task.hold());
                    change(id, PurchaseState.REFUNDING, Reason.TIME_IS_OVER);
                } else if (seats.sell(task.hold())) {
                    purchases.addTickets(id);
                    change(id, PurchaseState.CONFIRMED, null);
                } else {
                    change(id, PurchaseState.REFUNDING, Reason.SEATS_ARE_GONE);
                }
            }
            case FAIL -> {
                seats.stopPaying(task.hold());
                change(
                        id,
                        PurchaseState.FAILED,
                        status == PaymentStatus.DECLINED ? Reason.DECLINED : Reason.TIME_IS_OVER);
            }
            case REFUND -> {
                LOG.error("The payment provider took money after it had refused, giving it back: {}", id);
                change(id, PurchaseState.REFUNDING, null);
            }
            case CLOSE -> change(id, PurchaseState.REFUNDED, null);
        }
    }

    private void change(UUID id, PurchaseState state, @Nullable Reason reason) {
        purchases.change(id, state, reason);
        count(state);
    }

    private void count(PurchaseState state) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                entered.get(state).increment();
            }
        });
    }
}
