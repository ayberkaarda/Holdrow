package dev.holdrow.operations;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/**
 * What is waiting to be done, as metrics. Counters say what happened, but a purchase that got stuck is something that
 * does not happen. All instances measure the same database, so do not add their numbers up.
 */
@Component
public class Backlog {

    private static final Logger LOG = LoggerFactory.getLogger(Backlog.class);

    private record Reading(double purchases, double purchaseAge, double steps, double stepAge, double waiting) {}

    /** Not zero, which would mean that everything is fine. */
    private static final Reading UNKNOWN = new Reading(Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);

    private final JdbcClient jdbc;
    private volatile Reading last = UNKNOWN;

    Backlog(JdbcClient jdbc, MeterRegistry metrics) {
        this.jdbc = jdbc;
        Gauge.builder("holdrow.purchases.unfinished", this, backlog -> backlog.last.purchases())
                .description("Purchases that need another step")
                .register(metrics);
        Gauge.builder("holdrow.purchases.unfinished.age", this, backlog -> backlog.last.purchaseAge())
                .description("How long the slowest unfinished purchase has been in its state")
                .baseUnit("seconds")
                .register(metrics);
        Gauge.builder("holdrow.events.unpublished", this, backlog -> backlog.last.steps())
                .description("Steps of purchases that were not sent to Kafka yet")
                .register(metrics);
        Gauge.builder("holdrow.events.unpublished.age", this, backlog -> backlog.last.stepAge())
                .description("How long the oldest of them has been waiting")
                .baseUnit("seconds")
                .register(metrics);
        Gauge.builder("holdrow.line.waiting", this, backlog -> backlog.last.waiting())
                .description("People in all waiting rooms")
                .register(metrics);
    }

    @Scheduled(fixedDelayString = "${holdrow.backlog.interval}")
    public void measure() {
        try {
            last = jdbc.sql("""
                            select purchases.*, steps.*,
                                   (select count(*) from waiting w join event e on e.id = w.event_id
                                     where w.admitted_at is null and w.left_at is null and e.sale_closes_at > now()) as waiting
                              from (select count(*) as purchases,
                                           coalesce(extract(epoch from now() - min(s.at)), 0) as purchase_age
                                      from purchase p cross join lateral (
                                           select at from purchase_step where purchase_id = p.id
                                            order by position desc limit 1) s
                                     where p.state in ('PAYING', 'CANCELLING', 'REFUNDING')) purchases,
                                   (select count(*) as steps,
                                           coalesce(extract(epoch from now() - min(at)), 0) as step_age
                                      from purchase_step where published_at is null) steps
                            """).query((rs, row) -> reading(rs)).single();
        } catch (DataAccessException | TransactionException e) {
            last = UNKNOWN;
            LOG.warn("Could not measure what is waiting: {}", e.getMessage());
        }
    }

    private static Reading reading(ResultSet rs) throws SQLException {
        return new Reading(
                rs.getDouble("purchases"),
                // A step can be younger than the beginning of this statement.
                Math.max(0, rs.getDouble("purchase_age")),
                rs.getDouble("steps"),
                Math.max(0, rs.getDouble("step_age")),
                rs.getDouble("waiting"));
    }
}
