package dev.holdrow.holds;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.dao.IncorrectUpdateSemanticsDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The rows that say who has a seat. Whoever locks several of them does it in the order of their names.
 *
 * <p>With {@code for no key update}: the history of holds refers to the same rows, which shares a lock on their keys. A
 * full {@code for update} would wait for that, and two customers who both have it would wait for each other.
 */
@Repository
class SeatStock {

    /** Nobody has it, or the time of the one who had it is over and nobody has cleaned up yet. */
    private static final String IS_FREE =
            "(state = 'AVAILABLE' or (state = 'HELD' and held_until <= clock_timestamp()))";

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    SeatStock(JdbcClient jdbc, JdbcTemplate batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    /** The names that are not on sale for the event. */
    List<String> unknown(UUID event, Collection<String> seats) {
        return jdbc.sql("""
                        select s.id from unnest(cast(:seats as text[])) s (id)
                         where not exists (select from event_seat e where e.event_id = :event and e.seat_id = s.id)
                         order by s.id
                        """)
                .param("event", event)
                .param("seats", array(seats))
                .query(String.class)
                .list();
    }

    /** What somebody has at this moment. Waits for nobody. */
    SortedSet<String> taken(UUID event, Collection<String> seats) {
        return new TreeSet<>(jdbc.sql("""
                        select seat_id from event_seat
                         where event_id = :event and seat_id = any(cast(:seats as text[])) and not\s""" + IS_FREE)
                .param("event", event)
                .param("seats", array(seats))
                .query(String.class)
                .list());
    }

    /**
     * Gives those of the seats to a hold that are free, and returns the others. One statement for each seat, because one
     * for all of them would lock them in any order.
     */
    SortedSet<String> holdIfFree(UUID event, UUID hold, SortedSet<String> seats, Instant until) {
        List<String> names = List.copyOf(seats);
        int[] changed = batches.batchUpdate(
                "update event_seat set state = 'HELD', hold_id = ?, held_until = ?"
                        + " where event_id = ? and seat_id = ? and " + IS_FREE,
                names.stream()
                        .map(seat -> new Object[] {hold, until.atOffset(ZoneOffset.UTC), event, seat})
                        .toList());
        SortedSet<String> taken = new TreeSet<>();
        for (int i = 0; i < changed.length; i++) {
            if (changed[i] == 0) {
                taken.add(names.get(i));
            }
        }
        return taken;
    }

    /** Waits for everybody who is changing one of the seats, and returns those that are free then. */
    List<String> lockAvailable(UUID event, Collection<String> seats) {
        return lockAvailableTo(Optional.empty(), event, seats);
    }

    /** Like {@link #lockAvailable}, but what the hold itself has counts as free. */
    List<String> lockAvailableTo(Optional<UUID> hold, UUID event, Collection<String> seats) {
        // The state is not a condition: a seat that somebody has now, without a lock, may be free when this has waited
        // for the others. Rows that change while this waits are read again.
        return jdbc
                .sql("select seat_id, (state = 'HELD' and hold_id is not distinct from cast(:hold as uuid)) or "
                        + IS_FREE + """
                         as is_free from event_seat
                         where event_id = :event and seat_id = any(cast(:seats as text[]))
                         order by seat_id for no key update
                        """)
                .param("hold", hold.orElse(null))
                .param("event", event)
                .param("seats", array(seats))
                .query((rs, row) ->
                        rs.getBoolean("is_free") ? Optional.of(rs.getString("seat_id")) : Optional.<String>empty())
                .list()
                .stream()
                .flatMap(Optional::stream)
                .toList();
    }

    /** Gives free seats to a hold. */
    void hold(UUID event, UUID hold, Collection<String> seats, Instant until) {
        int changed = jdbc.sql("""
                        update event_seat set state = 'HELD', hold_id = :hold, held_until = :until
                         where event_id = :event and seat_id = any(cast(:seats as text[])) and\s""" + IS_FREE)
                .param("event", event)
                .param("hold", hold)
                .param("until", until.atOffset(ZoneOffset.UTC))
                .param("seats", array(seats))
                .update();
        if (changed != seats.size()) {
            throw new IncorrectUpdateSemanticsDataAccessException("A locked seat is not free any more");
        }
    }

    /** The seats must be locked. */
    void sell(UUID event, UUID hold, Collection<String> seats) {
        jdbc.sql("""
                        update event_seat set state = 'SOLD', hold_id = :hold, held_until = null
                         where event_id = :event and seat_id = any(cast(:seats as text[]))
                        """)
                .param("hold", hold)
                .param("event", event)
                .param("seats", array(seats))
                .update();
    }

    void giveBack(UUID hold) {
        freeAll(hold, "SOLD");
    }

    /** Makes the seats of a hold available. Leaves those alone that belong to somebody else by now. */
    void release(UUID hold) {
        freeAll(hold, "HELD");
    }

    private void freeAll(UUID hold, String state) {
        jdbc.sql("""
                        update event_seat e set state = 'AVAILABLE', hold_id = null, held_until = null
                          from (select event_id, seat_id from event_seat where hold_id = :hold and state = :state
                                 order by seat_id for no key update) mine
                         where e.event_id = mine.event_id and e.seat_id = mine.seat_id
                        """).param("hold", hold).param("state", state).update();
    }

    /** Makes seats available whose time is over. Skips what others are working on, they see the end themselves. */
    int releaseExpired(int most) {
        return jdbc.sql("""
                        with over as materialized (
                               select event_id, seat_id from event_seat
                                where state = 'HELD' and held_until <= statement_timestamp()
                                order by held_until limit :most for no key update skip locked)
                        update event_seat e set state = 'AVAILABLE', hold_id = null, held_until = null from over
                         where e.event_id = over.event_id and e.seat_id = over.seat_id
                        """).param("most", most).update();
    }

    static String[] array(Collection<String> seats) {
        return seats.toArray(String[]::new);
    }
}
