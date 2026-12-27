package dev.holdrow.purchases;

import dev.holdrow.domain.PurchaseState;
import dev.holdrow.holds.Hold;
import dev.holdrow.purchases.Purchase.Reason;
import dev.holdrow.purchases.Purchase.Ticket;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PurchaseStore {

    /** What is needed to go on with an unfinished purchase. */
    record Task(
            UUID id,
            UUID hold,
            PurchaseState state,
            long amountMinor,
            String currency,
            String method,
            int attempts,
            boolean isLate,
            boolean doorsAreOpen) {}

    private static final String TASK = """
             id, hold_id, state, amount_minor, currency, payment_method, attempts,
             pay_by <= statement_timestamp() as is_late,
             (select doors_at <= statement_timestamp() from event where event.id = event_id) as doors_are_open
            """;

    private static final String PURCHASE = """
            select p.*, s.seats, t.ticket_ids, t.ticket_seats
              from purchase p
             cross join lateral (select array_agg(seat_id order by seat_id) as seats
                                   from seat_hold_seat where hold_id = p.hold_id) s
             cross join lateral (select coalesce(array_agg(id order by seat_id), '{}') as ticket_ids,
                                        coalesce(array_agg(seat_id order by seat_id), '{}') as ticket_seats
                                   from ticket where purchase_id = p.id and state = 'VALID') t
            """;

    private final JdbcClient jdbc;

    PurchaseStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Due at once. */
    UUID add(String customer, Hold hold, String method) {
        return jdbc.sql("""
                        insert into purchase (event_id, hold_id, customer, payment_method, amount_minor, currency, pay_by)
                        select event_id, id, customer, :method, :amount, :currency, expires_at
                          from seat_hold where id = :hold and customer = :customer
                        returning id
                        """)
                .param("hold", hold.id())
                .param("customer", customer)
                .param("method", method)
                .param("amount", hold.totalMinor())
                .param("currency", hold.currency())
                .query(UUID.class)
                .single();
    }

    Optional<Purchase> find(String customer, UUID purchase) {
        return jdbc.sql(PURCHASE + " where p.id = :id and p.customer = :customer")
                .param("id", purchase)
                .param("customer", customer)
                .query((rs, row) -> purchase(rs))
                .optional();
    }

    /** The purchase that may still give tickets for a hold, or did. */
    Optional<Purchase> ofHold(String customer, UUID hold) {
        return jdbc.sql(PURCHASE + " where p.hold_id = :hold and p.customer = :customer and"
                        + " p.state in ('PAYING', 'CANCELLING', 'CONFIRMED')")
                .param("hold", hold)
                .param("customer", customer)
                .query((rs, row) -> purchase(rs))
                .optional();
    }

    List<Purchase> latest(String customer, int limit) {
        return jdbc.sql(PURCHASE + " where p.customer = :customer order by p.id desc limit :limit")
                .param("customer", customer)
                .param("limit", limit)
                .query((rs, row) -> purchase(rs))
                .list();
    }

    /** Reads the purchase and holds back everybody else who wants to change it. */
    Optional<Task> lock(UUID purchase) {
        return jdbc.sql("select" + TASK + "from purchase where id = :id for no key update")
                .param("id", purchase)
                .query((rs, row) -> task(rs))
                .optional();
    }

    /**
     * Takes purchases that are due. If this program dies, they are due again after the lease.
     *
     * <p>Materialized, because a subquery that skips locked rows finds others each time it runs.
     *
     * @param only one purchase, or null for any
     */
    List<Task> claim(@Nullable UUID only, int most, Duration lease) {
        return jdbc.sql("""
                        with due as materialized (
                               select id as due_id from purchase
                                where state in ('PAYING', 'CANCELLING', 'REFUNDING')
                                  and next_attempt_at <= statement_timestamp()
                                  and (cast(:only as uuid) is null or id = cast(:only as uuid))
                                order by next_attempt_at limit :most for no key update skip locked)
                        update purchase set attempts = attempts + 1,
                               next_attempt_at = statement_timestamp() + make_interval(secs => :lease)
                          from due where id = due_id
                        returning""" + TASK)
                .param("lease", lease.toMillis() / 1000.0)
                .param("only", only)
                .param("most", most)
                .query((rs, row) -> task(rs))
                .list();
    }

    /** The first attempt in the new state is due at once. Without a new reason the old one stays, unless all is well. */
    void change(UUID purchase, PurchaseState state, @Nullable Reason reason) {
        jdbc.sql("""
                        update purchase set state = :state, attempts = 0,
                               reason = case when :state = 'CONFIRMED' then null else coalesce(:reason, reason) end,
                               next_attempt_at = statement_timestamp()
                         where id = :id
                        """)
                .param("id", purchase)
                .param("state", state.name())
                .param("reason", reason == null ? null : reason.name())
                .update();
    }

    /** Tries again later, but not after the end of the hold if this is still about paying. */
    void tryAgain(Task task, Duration delay) {
        jdbc.sql("""
                        update purchase set next_attempt_at = case state
                               when 'PAYING' then least(statement_timestamp() + make_interval(secs => :delay),
                                                        greatest(pay_by, statement_timestamp()))
                               else statement_timestamp() + make_interval(secs => :delay) end
                         where id = :id and state = :state and attempts = :attempts
                        """)
                .param("id", task.id())
                .param("state", task.state().name())
                .param("attempts", task.attempts())
                .param("delay", delay.toMillis() / 1000.0)
                .update();
    }

    void addTickets(UUID purchase) {
        jdbc.sql("""
                        insert into ticket (purchase_id, event_id, seat_id)
                        select p.id, p.event_id, s.seat_id from purchase p join seat_hold_seat s on s.hold_id = p.hold_id
                         where p.id = :id
                        """).param("id", purchase).update();
    }

    void voidTickets(UUID purchase) {
        jdbc.sql("update ticket set state = 'VOID' where purchase_id = :id")
                .param("id", purchase)
                .update();
    }

    private static Task task(ResultSet rs) throws SQLException {
        return new Task(
                rs.getObject("id", UUID.class),
                rs.getObject("hold_id", UUID.class),
                PurchaseState.valueOf(rs.getString("state")),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                rs.getString("payment_method"),
                rs.getInt("attempts"),
                rs.getBoolean("is_late"),
                rs.getBoolean("doors_are_open"));
    }

    private static Purchase purchase(ResultSet rs) throws SQLException {
        String reason = rs.getString("reason");
        UUID[] tickets = (UUID[]) rs.getArray("ticket_ids").getArray();
        String[] ticketSeats = (String[]) rs.getArray("ticket_seats").getArray();
        return new Purchase(
                rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class),
                rs.getObject("hold_id", UUID.class),
                PurchaseState.valueOf(rs.getString("state")),
                reason == null ? null : Reason.valueOf(reason),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                instant(rs, "pay_by"),
                instant(rs, "created_at"),
                List.of((String[]) rs.getArray("seats").getArray()),
                IntStream.range(0, tickets.length)
                        .mapToObj(i -> new Ticket(tickets[i], ticketSeats[i]))
                        .toList());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
