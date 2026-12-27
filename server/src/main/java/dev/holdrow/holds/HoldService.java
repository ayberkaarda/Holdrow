package dev.holdrow.holds;

import dev.holdrow.catalog.Catalog;
import dev.holdrow.catalog.Event;
import dev.holdrow.domain.SaleWindow;
import dev.holdrow.domain.SeatSelection;
import dev.holdrow.line.Passes;
import dev.holdrow.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class HoldService {

    /** @param isNew false if the customer had exactly this hold already, for example because an answer was lost */
    record Result(Hold hold, boolean isNew) {}

    private final Catalog catalog;
    private final HoldStore holds;
    private final SeatStock stock;
    private final HoldStrategy strategy;
    private final Passes passes;
    private final TransactionTemplate transaction;
    private final Counter held;
    private final Counter taken;
    private final Counter released;

    HoldService(
            Catalog catalog,
            HoldStore holds,
            SeatStock stock,
            HoldStrategy strategy,
            Passes passes,
            TransactionTemplate transaction,
            MeterRegistry metrics) {
        this.catalog = catalog;
        this.holds = holds;
        this.stock = stock;
        this.strategy = strategy;
        this.passes = passes;
        this.transaction = transaction;
        this.held = attempts(metrics, "held");
        this.taken = attempts(metrics, "taken");
        this.released = Counter.builder("holdrow.holds.released")
                .description("Holds that a customer ended early")
                .register(metrics);
    }

    private static Counter attempts(MeterRegistry metrics, String result) {
        return Counter.builder("holdrow.holds")
                .description("Attempts to hold seats that were on sale")
                .tag("result", result)
                .register(metrics);
    }

    /** Holds all of the seats or none. */
    Result hold(String customer, UUID eventId, List<String> seats, @Nullable String pass) {
        Event event = catalog.event(eventId);
        SeatSelection selection = SeatSelection.of(seats);
        if (!selection.isWithin(event.seatsPerCustomer())) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "too_many_seats",
                    "Each customer can have %d seats for this event.".formatted(event.seatsPerCustomer()));
        }
        Optional<ApiException> refusal = event.admittedPerMinute() == null
                ? Optional.empty()
                : passes.refusal(pass, customer, eventId, holds::now);
        if (refusal.isPresent()) {
            // The seats that somebody has already need no pass.
            return new Result(sameAsBefore(customer, event, selection).orElseThrow(refusal::get), false);
        }
        HoldStrategy.Attempt attempt = strategy.begin(customer, eventId, selection.seats());
        Result result;
        try {
            if (attempt.taken().isEmpty()) {
                requireOnSale(event, selection);
                result = transaction.execute(status -> hold(customer, event, selection, attempt));
            } else {
                result = refuse(customer, event, selection, attempt.taken());
            }
        } catch (RuntimeException e) {
            attempt.failed();
            if (e instanceof SeatsTaken) {
                taken.increment();
            }
            throw e;
        }
        if (!result.isNew()) {
            attempt.failed();
        }
        if (result.isNew()) {
            held.increment();
        }
        return result;
    }

    private void requireOnSale(Event event, SeatSelection selection) {
        List<String> unknown = stock.unknown(event.id(), selection.seats());
        if (!unknown.isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "unknown_seats",
                    "Not on sale for this event: " + String.join(", ", unknown) + ".",
                    Map.of("seats", unknown));
        }
    }

    /**
     * The seats are taken, but maybe by the same customer, whose first answer was lost. In a rush most requests end here,
     * so this asks the database as little as possible.
     */
    private Result refuse(String customer, Event event, SeatSelection selection, SortedSet<String> seats) {
        Optional<Hold> active = holds.active(customer, event.id());
        if (active.isEmpty()) {
            throw notOpen(event, holds.now()).orElseGet(() -> new SeatsTaken(seats));
        }
        return new Result(same(active, selection).orElseThrow(HoldService::holdExists), false);
    }

    private static ApiException holdExists() {
        return new ApiException(
                HttpStatus.CONFLICT, "hold_exists", "You hold other seats for this event. Release them first.");
    }

    private Result hold(String customer, Event event, SeatSelection selection, HoldStrategy.Attempt seats) {
        Instant now = holds.now();
        Optional<ApiException> notOpen = notOpen(event, now);
        if (notOpen.isPresent()) {
            // Somebody who asks again after the last moment still gets the answer that was lost.
            return new Result(sameAsBefore(customer, event, selection).orElseThrow(notOpen::get), false);
        }
        Instant until = now.plusSeconds(event.holdSeconds());
        for (int attempt = 1; ; attempt++) {
            Optional<UUID> added = holds.add(event.id(), customer, selection.seats(), until);
            if (added.isPresent()) {
                // The new hold keeps other requests of this customer waiting, so nobody buys at the same moment.
                int tickets = holds.tickets(customer, event.id());
                if (tickets + selection.seats().size() > event.seatsPerCustomer()) {
                    throw new ApiException(
                            HttpStatus.CONFLICT,
                            "purchase_limit",
                            "You have %d tickets for this event. Each customer can have %d."
                                    .formatted(tickets, event.seatsPerCustomer()));
                }
                return new Result(take(customer, event, selection, added.get(), until, seats), true);
            }
            Optional<Hold> same = sameAsBefore(customer, event, selection);
            if (same.isPresent()) {
                return new Result(same.get(), false);
            }
            if (attempt == 2 || holds.active(customer, event.id()).isPresent()) {
                throw holdExists();
            }
            // The hold that was in the way has just ended.
        }
    }

    private Hold take(
            String customer,
            Event event,
            SeatSelection selection,
            UUID hold,
            Instant until,
            HoldStrategy.Attempt seats) {
        SortedSet<String> others = seats.take(new HoldStrategy.Claim(event.id(), hold, selection.seats(), until));
        if (!others.isEmpty()) {
            throw new SeatsTaken(others);
        }
        return holds.find(customer, hold).orElseThrow();
    }

    private static Optional<ApiException> notOpen(Event event, Instant now) {
        return switch (new SaleWindow(event.saleOpensAt(), event.saleClosesAt()).at(now)) {
            case OPEN -> Optional.empty();
            case NOT_YET_OPEN ->
                Optional.of(new ApiException(
                        HttpStatus.CONFLICT, "sale_not_open", "The sale opens at " + event.saleOpensAt() + "."));
            case CLOSED -> Optional.of(new ApiException(HttpStatus.CONFLICT, "sale_closed", "The sale is over."));
        };
    }

    private Optional<Hold> sameAsBefore(String customer, Event event, SeatSelection selection) {
        return same(holds.active(customer, event.id()), selection);
    }

    /** Asking again for the same seats is a repetition. Asking for others needs the first hold to be released. */
    private static Optional<Hold> same(Optional<Hold> active, SeatSelection selection) {
        if (active.filter(hold -> !hold.expiresAt().isAfter(hold.now())).isPresent()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "payment_running",
                    "Your time is over, but your payment is not finished. Wait for the result.");
        }
        return active.filter(hold -> SeatSelection.of(
                        hold.seats().stream().map(Hold.HeldSeat::id).toList())
                .equals(selection));
    }

    Hold find(String customer, UUID hold) {
        return holds.find(customer, hold).orElseThrow(() -> ApiException.notFound("hold", hold));
    }

    Hold active(String customer, UUID event) {
        return holds.active(customer, event)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "You hold no seats."));
    }

    /** Makes the seats available again. Releasing something that has ended changes nothing. */
    void release(String customer, UUID hold) {
        Hold known = find(customer, hold);
        Boolean ended = transaction.execute(status -> {
            boolean first = holds.release(hold);
            if (first) {
                stock.release(hold);
            }
            return first;
        });
        if (!Boolean.TRUE.equals(ended) && find(customer, hold).state() == Hold.State.PAYING) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "payment_running", "The seats are being paid for. Wait for the result.");
        }
        if (Boolean.TRUE.equals(ended)) {
            released.increment();
            strategy.givenBack(
                    known.eventId(),
                    known.seats().stream().map(Hold.HeldSeat::id).toList());
        }
    }
}
