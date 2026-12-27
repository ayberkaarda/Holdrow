package dev.holdrow.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import dev.holdrow.Infrastructure;
import dev.holdrow.purchases.PurchaseStore.Task;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class ClaimTest {

    /**
     * PostgreSQL may choose to run a subquery once for each row. One that skips locked rows then finds others each time.
     * With few statistics it does, and here it has no other choice.
     */
    @Test
    void theLimitHoldsForEveryPlan() throws Exception {
        try (Connection connection = Infrastructure.connection()) {
            connection.setAutoCommit(false);
            JdbcClient jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            jdbc.sql("""
                            set local session_replication_role = replica;
                            set local enable_hashjoin = off;
                            set local enable_mergejoin = off;
                            set local enable_hashagg = off;
                            set local enable_sort = off;
                            set local enable_material = off;
                            insert into purchase (event_id, hold_id, customer, payment_method, amount_minor, currency, pay_by)
                            select gen_random_uuid(), gen_random_uuid(), 'anna', 'ok', 1, 'EUR', now() + interval '1 hour'
                              from generate_series(1, 40)
                            """).update();
            PurchaseStore purchases = new PurchaseStore(jdbc);
            List<Task> tasks = purchases.claim(null, 4, Duration.ofSeconds(30));
            assertThat(tasks).hasSize(4);
            assertThat(purchases.claim(tasks.getFirst().id(), 1, Duration.ofSeconds(30)))
                    .as("nobody else gets it during the lease")
                    .isEmpty();
            connection.rollback();
        }
    }
}
