package dev.holdrow.purchases;

import dev.holdrow.domain.PurchaseState;
import dev.holdrow.purchases.Purchase.Reason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells others what became of purchases, for example to send tickets by mail (docs/adr/0005). Each step is published at
 * least once and in order for each purchase. Nothing that customers do waits for this.
 */
@Component
public class PurchaseEvents {

    /**
     * A purchase has come into a state.
     *
     * @param position 1 for the first step of the purchase. Who has seen this one or a later one can ignore the event
     */
    record Event(
            UUID purchaseId,
            int position,
            PurchaseState state,
            @Nullable Reason reason,
            Instant at,
            String customer,
            UUID eventId,
            List<String> seats,
            long totalMinor,
            String currency) {}

    private record Step(long id, Event event) {}

    public static final String TOPIC = "holdrow.purchases";

    private static final Logger LOG = LoggerFactory.getLogger(PurchaseEvents.class);
    private static final int BATCH = 200;

    /** Any number that nobody else uses for a lock in this database. */
    private static final long LOCK = 4_815_162_342L;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    PurchaseEvents(
            JdbcClient jdbc,
            PlatformTransactionManager transactions,
            KafkaTemplate<String, String> kafka,
            JsonMapper json) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.kafka = kafka;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${holdrow.events.interval}")
    public void publish() {
        try {
            int published;
            do {
                published = transaction.execute(status -> publishBatch());
            } while (published == BATCH);
        } catch (DataAccessException
                | TransactionException
                | KafkaException
                // From the client itself, for example if the service is stopping.
                | org.apache.kafka.common.KafkaException
                | CompletionException e) {
            LOG.warn("Could not publish what became of purchases, will try again: {}", e.getMessage());
        }
    }

    /** If anything fails nothing is marked, and all of it is sent again. */
    private int publishBatch() {
        // One instance at a time, or the steps of a purchase could overtake each other.
        if (!jdbc.sql("select pg_try_advisory_xact_lock(:lock)")
                .param("lock", LOCK)
                .query(Boolean.class)
                .single()) {
            return 0;
        }
        List<Step> steps =
                jdbc.sql("""
                        select s.id, s.purchase_id, s.position, s.state, s.reason, s.at,
                               p.customer, p.event_id, p.amount_minor, p.currency,
                               array(select seat_id from seat_hold_seat where hold_id = p.hold_id order by seat_id) as seats
                          from purchase_step s join purchase p on p.id = s.purchase_id
                         where s.published_at is null order by s.id limit :most
                        """).param("most", BATCH).query((rs, row) -> step(rs)).list();
        if (steps.isEmpty()) {
            return 0;
        }
        List<CompletableFuture<?>> sent = new ArrayList<>();
        for (Step step : steps) {
            sent.add(kafka.send(TOPIC, step.event().purchaseId().toString(), json.writeValueAsString(step.event())));
        }
        CompletableFuture.allOf(sent.toArray(CompletableFuture[]::new)).join();
        jdbc.sql("update purchase_step set published_at = clock_timestamp() where id = any(:ids)")
                .param("ids", steps.stream().map(Step::id).toArray(Long[]::new))
                .update();
        return steps.size();
    }

    private static Step step(ResultSet rs) throws SQLException {
        String reason = rs.getString("reason");
        return new Step(
                rs.getLong("id"),
                new Event(
                        rs.getObject("purchase_id", UUID.class),
                        rs.getInt("position"),
                        PurchaseState.valueOf(rs.getString("state")),
                        reason == null ? null : Reason.valueOf(reason),
                        rs.getObject("at", OffsetDateTime.class).toInstant(),
                        rs.getString("customer"),
                        rs.getObject("event_id", UUID.class),
                        List.of((String[]) rs.getArray("seats").getArray()),
                        rs.getLong("amount_minor"),
                        rs.getString("currency")));
    }
}
