package dev.holdrow.line;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class LineStore {

    /** One customer in the line. The time is that of the database when it was read. */
    record Entry(@Nullable Instant admittedAt, boolean hasLeft, Instant now) {}

    /**
     * Everybody who is waiting.
     *
     * @param positions 1 for the next one to go in
     * @param readAt the time of the database
     */
    record Waiting(Map<String, Integer> positions, Instant readAt) {}

    record Room(int perMinute, Instant nextAt, Instant now) {}

    private final JdbcClient jdbc;

    LineStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** At the end of the line. Who is waiting or has a pass that is still good keeps what they have. */
    void join(UUID event, String customer, Duration passLifetime) {
        jdbc.sql("""
                        insert into waiting as w (event_id, customer) values (:event, :customer)
                        on conflict (event_id, customer) do update
                           set place = excluded.place, joined_at = now(), admitted_at = null, left_at = null
                         where w.left_at is not null
                            or w.admitted_at <= statement_timestamp() - make_interval(secs => :lifetime)
                        """)
                .param("event", event)
                .param("customer", customer)
                .param("lifetime", passLifetime.toMillis() / 1000.0)
                .update();
    }

    void leave(UUID event, String customer) {
        jdbc.sql("""
                        update waiting set left_at = statement_timestamp()
                         where event_id = :event and customer = :customer and left_at is null
                        """).param("event", event).param("customer", customer).update();
    }

    Optional<Entry> find(UUID event, String customer) {
        return jdbc.sql("""
                        select admitted_at, left_at is not null as has_left, clock_timestamp() as now
                          from waiting where event_id = :event and customer = :customer
                        """)
                .param("event", event)
                .param("customer", customer)
                .query((rs, row) -> new Entry(instant(rs, "admitted_at"), rs.getBoolean("has_left"), now(rs)))
                .optional();
    }

    Waiting line(UUID event) {
        Map<String, Integer> positions = new HashMap<>();
        Instant[] readAt = {Instant.EPOCH};
        jdbc.sql("""
                        select customer, statement_timestamp() as now from waiting
                         where event_id = :event and admitted_at is null and left_at is null order by place
                        """).param("event", event).query(rs -> {
            positions.put(rs.getString("customer"), positions.size() + 1);
            if (positions.size() == 1) {
                readAt[0] = now(rs);
            }
        });
        return new Waiting(positions, readAt[0]);
    }

    /** Events with somebody in the line and an open sale. */
    List<UUID> busy() {
        return jdbc.sql("""
                        select r.event_id from waiting_room r join event e on e.id = r.event_id
                         where e.sale_opens_at <= statement_timestamp() and e.sale_closes_at > statement_timestamp()
                           and r.next_at <= statement_timestamp()
                           and exists (select from waiting w where w.event_id = r.event_id
                                          and w.admitted_at is null and w.left_at is null)
                        """).query(UUID.class).list();
    }

    /** Empty if somebody else is letting people in at this moment. */
    Optional<Room> lock(UUID event) {
        return jdbc.sql("""
                        select per_minute, next_at, clock_timestamp() as now from waiting_room
                         where event_id = :event for no key update skip locked
                        """)
                .param("event", event)
                .query((rs, row) -> new Room(
                        rs.getInt("per_minute"),
                        rs.getObject("next_at", OffsetDateTime.class).toInstant(),
                        now(rs)))
                .optional();
    }

    /** Lets the first ones in and returns how many there were. The room must be locked. */
    int admit(UUID event, int most) {
        return jdbc.sql("""
                        with next as materialized (
                               select customer as who from waiting
                                where event_id = :event and admitted_at is null and left_at is null
                                order by place limit :most for no key update skip locked)
                        update waiting set admitted_at = clock_timestamp() from next
                         where event_id = :event and customer = who
                        """).param("event", event).param("most", most).update();
    }

    void next(UUID event, Instant at) {
        jdbc.sql("update waiting_room set next_at = :at where event_id = :event")
                .param("event", event)
                .param("at", at.atOffset(ZoneOffset.UTC))
                .update();
    }

    private static Instant now(ResultSet rs) throws SQLException {
        return rs.getObject("now", OffsetDateTime.class).toInstant();
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
