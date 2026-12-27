package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

/** Many customers at the same moment. */
@IntegrationTest
@TestPropertySource(properties = "holdrow.holds.strategy=pessimistic")
class HoldRaceTest {

    @Autowired
    Api api;

    @Test
    void oneSeatHasOneWinner() throws Exception {
        String event = api.onSale(1);
        List<Integer> answers = Parallel.run(IntStream.range(0, 100)
                .<Callable<Integer>>mapToObj(i -> {
                    Client customer = api.customer();
                    return () -> customer.hold(event, "A1").status();
                })
                .toList());
        assertThat(answers).containsOnlyOnce(201).allMatch(status -> status == 201 || status == 409);
    }

    /** The seats overlap and are named in any order, so customers could wait for each other or get only a part. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3})
    void everybodyGetsAllOrNothing(long seed) throws Exception {
        String event = api.onSale(2);
        Random random = new Random(seed);
        List<Callable<Response>> attempts = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            Client customer = api.customer();
            Set<String> wanted = new HashSet<>();
            while (wanted.size() < 1 + i % 4) {
                wanted.add("AB".charAt(random.nextInt(2)) + "" + (1 + random.nextInt(10)));
            }
            String[] seats = wanted.toArray(String[]::new);
            attempts.add(() -> {
                Response answer = customer.hold(event, seats);
                if (answer.status() == 201) {
                    assertThat(answer.body().path("seats")).hasSize(seats.length);
                }
                return answer;
            });
        }
        List<String> held = new ArrayList<>();
        for (Response answer : Parallel.run(attempts)) {
            if (answer.status() == 201) {
                answer.body()
                        .path("seats")
                        .forEach(seat -> held.add(seat.path("id").asString()));
            } else {
                assertThat(answer.problem(409)).isEqualTo("seats_taken");
            }
        }
        assertThat(held).doesNotHaveDuplicates().isNotEmpty();
        List<String> shown = new ArrayList<>();
        api.anybody()
                .get("/v1/events/" + event + "/availability")
                .body()
                .path("held")
                .forEach(seat -> shown.add(seat.asString()));
        assertThat(shown).containsExactlyInAnyOrderElementsOf(held);
    }

    /** A second tab, or a client that sends again before the first answer is there. */
    @Test
    void oneCustomerCannotGetTwoHoldsAtOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            String event = api.onSale(1);
            Client anna = api.customer();
            List<Response> answers = Parallel.run(List.of(
                    () -> anna.hold(event, "A1", "A2", "A3", "A4"),
                    () -> anna.hold(event, "A5", "A6", "A7", "A8"),
                    () -> anna.hold(event, "A1", "A2", "A3", "A4"),
                    () -> anna.hold(event, "A5", "A6", "A7", "A8")));
            assertThat(answers).extracting(Response::status).containsOnlyOnce(201);
            assertThat(answers).extracting(Response::status).containsOnly(200, 201, 409);
            assertThat(answers)
                    .filteredOn(answer -> answer.status() < 300)
                    .extracting(answer -> answer.text("id"))
                    .containsOnly(answers.stream()
                            .filter(answer -> answer.status() == 201)
                            .findFirst()
                            .orElseThrow()
                            .text("id"));
            assertThat(api.anybody()
                            .get("/v1/events/" + event + "/availability")
                            .body()
                            .path("held"))
                    .hasSize(4);
        }
    }

    /** Customers who give back while others want the same seats. Nobody may be left with a part, and nothing may hang. */
    @Test
    void givingBackAndTakingAtTheSameTime() throws Exception {
        String event = api.onSale(1);
        List<Callable<Integer>> customers = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            Client customer = api.customer();
            Random random = new Random(i);
            customers.add(() -> {
                int got = 0;
                for (int round = 0; round < 12; round++) {
                    int first = 1 + random.nextInt(7);
                    Response answer = customer.hold(event, "A" + (first + 2), "A" + first, "A" + (first + 1));
                    if (answer.status() == 201) {
                        got++;
                        customer.delete("/v1/holds/" + answer.text("id")).expect(204);
                    } else {
                        assertThat(answer.problem(409)).isEqualTo("seats_taken");
                    }
                }
                return got;
            });
        }
        assertThat(Parallel.run(customers).stream().mapToInt(got -> got).sum()).isPositive();
        assertThat(api.anybody()
                        .get("/v1/events/" + event + "/availability")
                        .body()
                        .path("held")
                        .isEmpty())
                .isTrue();
    }

    /** Ben waits for one seat. Meanwhile the other one is given back, so in the end nobody has either of them. */
    @Test
    void whatChangesWhileWaitingCounts() throws Exception {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A2").expect(201).text("id");
        Client ben = api.customer();
        try (Connection connection = Infrastructure.connection();
                Statement statement = connection.createStatement();
                ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            connection.setAutoCommit(false);
            statement.execute("select from event_seat where event_id = '" + event + "' and seat_id = 'A1' for update");
            Future<Response> answer = threads.submit(() -> ben.hold(event, "A1", "A2"));
            awaitSomebodyWaiting();
            anna.delete("/v1/holds/" + hold).expect(204);
            connection.rollback();
            answer.get().expect(201);
        }
    }

    static void awaitSomebodyWaiting() {
        JdbcClient admin = Infrastructure.admin();
        await().until(() -> admin.sql("select count(*) from pg_locks where not granted")
                        .query(Integer.class)
                        .single()
                > 0);
    }
}
