package dev.holdrow.holds;

import dev.holdrow.catalog.Catalog;
import dev.holdrow.catalog.Event;
import dev.holdrow.domain.SaleWindow;
import dev.holdrow.domain.SeatSelection;
import dev.holdrow.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.UUID;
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
    private final TransactionTemplate transaction;
    private final Counter held;
    private final Counter taken;
    private final Counter released;

    HoldService(
            Catalog catalog,
            HoldStore holds,
            SeatStock stock,
            HoldStrategy strategy,
            TransactionTemplate transaction,
            MeterRegistry metrics) {
        this.catalog = catalog;
        this.holds = holds;
        this.stock = stock;
        this.strategy = strategy;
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
    Result hold(String customer, UUID eventId, List<String> seats) {
        Event event = catalog.event(eventId);
        SeatSelection selection = SeatSelection.of(seats);
        if (!selection.isWithin(event.seatsPerCustomer())) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "too_many_seats",
                    "Each customer can have %d seats for this event.".formatted(event.seatsPerCustomer()));
        }
        List<String> unknown = stock.unknown(eventId, selection.seats());
        if (!unknown.isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "unknown_seats",
                    "Not on sale for this event: " + String.join(", ", unknown) + ".",
                    Map.of("seats", unknown));
        }
        Result result;
        try {
            result = transaction.execute(status -> hold(customer, event, selection));
        } catch (SeatsTaken e) {
            taken.increment();
            throw e;
        }
        if (result.isNew()) {
            held.increment();
        }
        return result;
    }

    private Result hold(String customer, Event event, SeatSelection selection) {
        Instant now = holds.now();
        requireOpen(event, now);
        Instant until = now.plusSeconds(event.holdSeconds());
        Optional<UUID> added = holds.add(event.id(), customer, selection.seats(), until);
        if (added.isEmpty()) {
            return new Result(sameAsBefore(customer, event, selection), false);
        }
        SortedSet<String> others =
                strategy.take(new HoldStrategy.Claim(event.id(), added.get(), selection.seats(), until));
        if (!others.isEmpty()) {
            throw new SeatsTaken(others);
        }
        return new Result(holds.find(customer, added.get()).orElseThrow(), true);
    }

    private static void requireOpen(Event event, Instant now) {
        SaleWindow.State state = new SaleWindow(event.saleOpensAt(), event.saleClosesAt()).at(now);
        if (state != SaleWindow.State.OPEN) {
            boolean early = state == SaleWindow.State.NOT_YET_OPEN;
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    early ? "sale_not_open" : "sale_closed",
                    early ? "The sale opens at " + event.saleOpensAt() + "." : "The sale is over.");
        }
    }

    /** Asking again for the same seats is a repetition. Asking for others needs the first hold to be released. */
    private Hold sameAsBefore(String customer, Event event, SeatSelection selection) {
        return holds.active(customer, event.id())
                .filter(hold -> SeatSelection.of(
                                hold.seats().stream().map(Hold.HeldSeat::id).toList())
                        .equals(selection))
                .orElseThrow(() -> new ApiException(
                        HttpStatus.CONFLICT,
                        "hold_exists",
                        "You hold other seats for this event. Release them first."));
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
        find(customer, hold);
        Boolean ended = transaction.execute(status -> {
            boolean first = holds.release(hold);
            if (first) {
                stock.release(hold);
            }
            return first;
        });
        if (Boolean.TRUE.equals(ended)) {
            released.increment();
        }
    }
}
