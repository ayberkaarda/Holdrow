package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@Import(RedisConnection.class)
@TestPropertySource(properties = "holdrow.holds.strategy=redis")
class RedisHoldRaceTest extends HoldRaceTest {
    /** What somebody has at the first look is refused without waiting. Everything after that is decided by the rows. */
    @Test
    @Override
    void whatChangesWhileWaitingCounts() throws Exception {
        for (boolean othersGetIt : new boolean[] {false, true}) {
            String event = api.onSale(1);
            Client ben = api.customer();
            try (Connection connection = Infrastructure.connection();
                    Statement statement = connection.createStatement();
                    ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
                connection.setAutoCommit(false);
                statement.execute("set session_replication_role = replica");
                statement.execute("update event_seat set state = 'HELD', hold_id = gen_random_uuid(),"
                        + " held_until = now() + interval '1 hour' where event_id = '" + event
                        + "' and seat_id = 'A1'");
                Future<Response> answer = threads.submit(() -> ben.hold(event, "A1", "A2"));
                awaitSomebodyWaiting();
                if (othersGetIt) {
                    connection.commit();
                    assertThat(answer.get().expect(409).body().path("seats").toString())
                            .isEqualTo("[\"A1\"]");
                    api.customer().hold(event, "A2").expect(201);
                } else {
                    connection.rollback();
                    answer.get().expect(201);
                }
            }
        }
    }
}
