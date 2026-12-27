package dev.holdrow.holds;

import dev.holdrow.holds.Hold.HeldSeat;
import dev.holdrow.holds.Hold.State;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Holds with their history. A hold whose time is over counts as expired, also before it is marked. */
@Repository
class HoldStore {

    private static final String HOLD = """
            select h.id, h.event_id, h.expires_at, e.currency, statement_timestamp() as now,
                   case when h.state = 'ACTIVE' and h.expires_at <= statement_timestamp() then 'EXPIRED' else h.state end as state,
                   s.seats, s.categories, s.amounts
              from seat_hold h join event e on e.id = h.event_id
             cross join lateral (
                select array_agg(s.seat_id order by s.seat_id) as seats, array_agg(p.name order by s.seat_id) as categories,
                       array_agg(p.amount_minor order by s.seat_id) as amounts
                  from seat_hold_seat s
                  join event_seat t on t.event_id = s.event_id and t.seat_id = s.seat_id
                  join price_category p on p.event_id = t.event_id and p.name = t.category
                 where s.hold_id = h.id) s
            """;

    private final JdbcClient jdbc;

    HoldStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The clock that decides about sales and holds. */
    Instant now() {
        return jdbc.sql("select clock_timestamp()")
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }

    /**
     * Adds an active hold. If the customer is just getting another one for the event, this waits for it.
     *
     * @return empty if the customer has one that has not ended
     */
    Optional<UUID> add(UUID event, String customer, Collection<String> seats, Instant until) {
        jdbc.sql("""
                        update seat_hold set state = 'EXPIRED', ended_at = expires_at
                         where event_id = :event and customer = :customer and state = 'ACTIVE'
                           and expires_at <= statement_timestamp()
                        """).param("event", event).param("customer", customer).update();
        Optional<UUID> added = jdbc.sql("""
                        insert into seat_hold (event_id, customer, expires_at) values (:event, :customer, :until)
                        on conflict (event_id, customer) where state in ('ACTIVE', 'PAYING') do nothing returning id
                        """)
                .param("event", event)
                .param("customer", customer)
                .param("until", until.atOffset(ZoneOffset.UTC))
                .query(UUID.class)
                .optional();
        added.ifPresent(hold -> jdbc.sql("""
                        insert into seat_hold_seat (hold_id, event_id, seat_id)
                        select :hold, :event, s from unnest(cast(:seats as text[])) s
                        """)
                .param("hold", hold)
                .param("event", event)
                .param("seats", SeatStock.array(seats))
                .update());
        return added;
    }

    /** How many valid tickets the customer has bought for the event. */
    int tickets(String customer, UUID event) {
        return jdbc.sql("""
                        select count(*) from purchase p join ticket t on t.purchase_id = p.id and t.state = 'VALID'
                         where p.event_id = :event and p.customer = :customer
                        """)
                .param("event", event)
                .param("customer", customer)
                .query(Integer.class)
                .single();
    }

    /** Nobody finds the hold of another customer. */
    Optional<Hold> find(String customer, UUID hold) {
        return jdbc.sql(HOLD + " where h.id = :hold and h.customer = :customer")
                .param("hold", hold)
                .param("customer", customer)
                .query((rs, row) -> hold(rs))
                .optional();
    }

    Optional<Hold> active(String customer, UUID event) {
        return jdbc.sql(HOLD + """
                         where h.event_id = :event and h.customer = :customer
                           and (h.state = 'PAYING' or (h.state = 'ACTIVE' and h.expires_at > statement_timestamp()))
                        """)
                .param("event", event)
                .param("customer", customer)
                .query((rs, row) -> hold(rs))
                .optional();
    }

    private static Hold hold(ResultSet rs) throws SQLException {
        String[] ids = (String[]) rs.getArray("seats").getArray();
        String[] categories = (String[]) rs.getArray("categories").getArray();
        Long[] amounts = (Long[]) rs.getArray("amounts").getArray();
        List<HeldSeat> seats = IntStream.range(0, ids.length)
                .mapToObj(i -> new HeldSeat(ids[i], categories[i], amounts[i]))
                .toList();
        return new Hold(
                rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class),
                State.valueOf(rs.getString("state")),
                seats,
                seats.stream().mapToLong(HeldSeat::amountMinor).sum(),
                rs.getString("currency"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                rs.getObject("now", OffsetDateTime.class).toInstant());
    }

    /** Holds back everybody else who wants to change the hold. */
    void lock(UUID hold) {
        jdbc.sql("select id from seat_hold where id = :hold for no key update")
                .param("hold", hold)
                .query(UUID.class)
                .optional();
    }

    List<String> seats(UUID hold) {
        return jdbc.sql("select seat_id from seat_hold_seat where hold_id = :hold")
                .param("hold", hold)
                .query(String.class)
                .list();
    }

    UUID event(UUID hold) {
        return jdbc.sql("select event_id from seat_hold where id = :hold")
                .param("hold", hold)
                .query(UUID.class)
                .single();
    }

    boolean startPaying(UUID hold) {
        return jdbc.sql("""
                                update seat_hold set state = 'PAYING'
                                 where id = :hold and state = 'ACTIVE' and expires_at > statement_timestamp()
                                """).param("hold", hold).update() == 1;
    }

    /** The seats are sold, also if paying had stopped or the time was over. */
    void complete(UUID hold) {
        jdbc.sql("update seat_hold set state = 'COMPLETED', ended_at = statement_timestamp() where id = :hold")
                .param("hold", hold)
                .update();
    }

    /** Active again if there is time left. */
    void stopPaying(UUID hold) {
        jdbc.sql("""
                        update seat_hold
                           set state = case when expires_at > statement_timestamp() then 'ACTIVE' else 'EXPIRED' end,
                               ended_at = case when expires_at > statement_timestamp() then null else expires_at end
                         where id = :hold and state = 'PAYING'
                        """).param("hold", hold).update();
    }

    /** Ends an active hold early. Returns false if it had ended. */
    boolean release(UUID hold) {
        return jdbc.sql("""
                                update seat_hold set state = 'RELEASED', ended_at = statement_timestamp()
                                 where id = :hold and state = 'ACTIVE' and expires_at > statement_timestamp()
                                """).param("hold", hold).update() == 1;
    }

    /** Marks holds whose time is over. Skips those that somebody is working on. */
    int expire(int most) {
        return jdbc.sql("""
                        with over as materialized (
                               select id from seat_hold where state = 'ACTIVE' and expires_at <= statement_timestamp()
                                order by expires_at limit :most for no key update skip locked)
                        update seat_hold h set state = 'EXPIRED', ended_at = h.expires_at from over
                         where h.id = over.id
                        """).param("most", most).update();
    }
}
