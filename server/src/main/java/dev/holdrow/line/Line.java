package dev.holdrow.line;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import dev.holdrow.catalog.Catalog;
import dev.holdrow.catalog.Event;
import dev.holdrow.domain.Admission;
import dev.holdrow.domain.SaleWindow;
import dev.holdrow.line.LineStore.Entry;
import dev.holdrow.line.LineStore.Room;
import dev.holdrow.line.LineStore.Waiting;
import dev.holdrow.line.Place.State;
import dev.holdrow.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** The waiting rooms in front of sales (docs/adr/0007). */
@Service
public class Line {

    private static final Logger LOG = LoggerFactory.getLogger(Line.class);

    /** In seconds, between two questions for the position. */
    private static final long SHORTEST_PAUSE = 2;

    private static final long LONGEST_PAUSE = 30;

    private final LineStore store;
    private final Catalog catalog;
    private final Passes passes;
    private final LineProperties properties;
    private final TransactionTemplate transaction;
    private final Counter admitted;

    /**
     * Everybody in the line asks for their position again and again. One query in a second for each event answers all of
     * them.
     */
    private final LoadingCache<UUID, Waiting> lines;

    /** What does not change after an event was added. Its sale state does, and must not be taken from here. */
    private final LoadingCache<UUID, Event> rooms;

    Line(
            LineStore store,
            Catalog catalog,
            Passes passes,
            LineProperties properties,
            PlatformTransactionManager transactions,
            MeterRegistry metrics) {
        this.store = store;
        this.catalog = catalog;
        this.passes = passes;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactions);
        this.admitted = Counter.builder("holdrow.line.admitted")
                .description("People who got a pass")
                .register(metrics);
        this.lines = Caffeine.newBuilder()
                .maximumSize(1_000)
                .expireAfterWrite(Duration.ofSeconds(1))
                .build(store::line);
        this.rooms = Caffeine.newBuilder()
                .maximumSize(1_000)
                .expireAfterWrite(Duration.ofMinutes(5))
                .build(this::withRoom);
    }

    Place join(String customer, UUID eventId) {
        Event event = withRoom(eventId);
        if (event.saleState() == SaleWindow.State.CLOSED) {
            throw new ApiException(HttpStatus.CONFLICT, "sale_closed", "The sale is over.");
        }
        store.join(eventId, customer, properties.passLifetime());
        return inDatabase(customer, event);
    }

    Place find(String customer, UUID eventId) {
        Event event = rooms.get(eventId);
        Waiting line = lines.get(eventId);
        Integer position = line.positions().get(customer);
        return position == null ? inDatabase(customer, event) : waiting(event, position, line.readAt());
    }

    /** Who has left cannot come back to the same place. Leaving twice changes nothing. */
    void leave(String customer, UUID eventId) {
        store.leave(eventId, customer);
        lines.invalidate(eventId);
    }

    private Event withRoom(UUID eventId) {
        Event event = catalog.event(eventId);
        if (event.admittedPerMinute() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "no_waiting_room", "This event has no waiting room.");
        }
        return event;
    }

    private Place inDatabase(String customer, Event event) {
        Entry entry = store.find(event.id(), customer)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "You are not in the line."));
        int perMinute = event.admittedPerMinute();
        if (entry.hasLeft()) {
            return new Place(event.id(), State.LEFT, null, null, null, perMinute, null, null);
        }
        if (entry.admittedAt() != null) {
            Instant until = entry.admittedAt().plus(properties.passLifetime());
            return entry.now().isBefore(until)
                    ? new Place(
                            event.id(),
                            State.ADMITTED,
                            null,
                            null,
                            null,
                            perMinute,
                            passes.issue(customer, event.id(), until),
                            until)
                    : new Place(event.id(), State.EXPIRED, null, null, null, perMinute, null, null);
        }
        // Who came after the line was read is behind everybody in it.
        Map<String, Integer> positions = lines.get(event.id()).positions();
        return waiting(event, positions.getOrDefault(customer, positions.size() + 1), entry.now());
    }

    private static Place waiting(Event event, int position, Instant now) {
        int perMinute = event.admittedPerMinute();
        if (!now.isBefore(event.saleClosesAt())) {
            return new Place(event.id(), State.SALE_CLOSED, null, null, null, perMinute, null, null);
        }
        Duration wait = new Admission(perMinute).waitAt(position);
        if (now.isBefore(event.saleOpensAt())) {
            wait = wait.plus(Duration.between(now, event.saleOpensAt()));
        }
        long seconds = wait.toSeconds();
        return new Place(
                event.id(),
                State.WAITING,
                position,
                seconds,
                Math.clamp(seconds / 10, SHORTEST_PAUSE, LONGEST_PAUSE),
                perMinute,
                null,
                null);
    }

    @Scheduled(fixedDelayString = "${holdrow.line.interval}")
    public void admit() {
        try {
            for (UUID event : store.busy()) {
                int people = transaction.execute(status -> admit(event));
                if (people > 0) {
                    lines.invalidate(event);
                }
                admitted.increment(people);
            }
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Could not let people in, will try again: {}", e.getMessage());
        }
    }

    private int admit(UUID event) {
        Room room = store.lock(event).orElse(null);
        if (room == null) {
            return 0;
        }
        Admission admission = new Admission(room.perMinute());
        int possible =
                admission.at(room.now(), room.nextAt(), Integer.MAX_VALUE).people();
        int people = possible == 0 ? 0 : store.admit(event, possible);
        store.next(event, admission.at(room.now(), room.nextAt(), people).nextAt());
        return people;
    }
}
