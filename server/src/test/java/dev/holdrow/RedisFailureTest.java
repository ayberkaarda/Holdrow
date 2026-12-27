package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.DockerClientFactory;

/** Redis may be away, forget everything or be wrong. No seat is held twice, and people still get seats. */
@IntegrationTest
@Import(RedisConnection.class)
@TestPropertySource(properties = "holdrow.holds.strategy=redis")
class RedisFailureTest {

    @Autowired
    Api api;

    @Test
    void theSaleGoesOnWhenRedisStopsInTheMiddle() throws Exception {
        awaitClaims();
        String event = api.onSale(4);
        var docker = DockerClientFactory.instance().client();
        String redis = Infrastructure.Redis.CONTAINER.getContainerId();
        try {
            List<String> held = assertTimeout(
                    Duration.ofSeconds(15),
                    () -> race(event, () -> docker.pauseContainerCmd(redis).exec()));
            assertThat(held).hasSize(40).doesNotHaveDuplicates();
        } finally {
            docker.unpauseContainerCmd(redis).exec();
        }
    }

    @Test
    void redisCanForgetEverything() throws Exception {
        String event = api.onSale(4);
        List<String> held = race(event, () -> Infrastructure.Redis.command("flushall"));
        assertThat(held).hasSize(40).doesNotHaveDuplicates();
        Infrastructure.Redis.command("flushall");
        assertThat(api.customer().hold(event, "A1").problem(409)).isEqualTo("seats_taken");
    }

    /** Whatever goes wrong with a claim, for example because the service dies, it cannot do harm for long. */
    @Test
    void redisIsNeverBelievedForLong() {
        awaitClaims();
        String event = api.onSale(1);
        Client anna = api.customer();
        anna.hold(event, "A1").expect(201);
        assertThat(claim(event, "A1")).isBetween(1L, 3_000L);
        // Refused after the claim, because Anna has another hold. It is given back at once.
        assertThat(anna.hold(event, "A2").problem(409)).isEqualTo("hold_exists");
        assertThat(claim(event, "A2")).isEqualTo(-2);
        // The database is asked again when the claim is over, and its answer is remembered for as long.
        Infrastructure.Redis.command("flushall");
        assertThat(api.customer().hold(event, "A1", "A3").problem(409)).isEqualTo("seats_taken");
        assertThat(claim(event, "A1")).isBetween(1L, 3_000L);
        assertThat(claim(event, "A3")).as("this one is free").isEqualTo(-2);
        api.customer().hold(event, "A3").expect(201);
    }

    @Test
    void releasedSeatsAreFreeForOthersAtOnce() {
        awaitClaims();
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1", "A2").expect(201).text("id");
        assertThat(claim(event, "A2")).isPositive();
        anna.delete("/v1/holds/" + hold).expect(204);
        api.customer().hold(event, "A2").expect(201);
    }

    /** Redis does not hear that the seats are free again. */
    @Test
    void whatWasReleasedWithoutRedisIsNotBlockedForLong() {
        awaitClaims();
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1", "A2").expect(201).text("id");
        var docker = DockerClientFactory.instance().client();
        String redis = Infrastructure.Redis.CONTAINER.getContainerId();
        docker.pauseContainerCmd(redis).exec();
        try {
            for (int i = 3; i <= 10; i++) {
                Client other = api.customer();
                String soon = other.hold(event, "A" + i).expect(201).text("id");
                other.delete("/v1/holds/" + soon).expect(204);
            }
            // By now the service does not even try to tell Redis.
            anna.delete("/v1/holds/" + hold).expect(204);
        } finally {
            docker.unpauseContainerCmd(redis).exec();
        }
        // Before that nobody asks Redis, so nobody would be refused.
        awaitClaims();
        for (int i = 1; i <= 10; i++) {
            String seat = "A" + i;
            Client ben = api.customer();
            await().atMost(Duration.ofSeconds(6))
                    .until(() -> ben.hold(event, seat).status() == 201);
        }
    }

    /** 200 customers look for one of 40 seats, each in up to eight places. Something happens to Redis in the middle. */
    private List<String> race(String event, Runnable happens) throws Exception {
        AtomicInteger answers = new AtomicInteger();
        List<Callable<String>> everybody = new ArrayList<>();
        everybody.add(() -> {
            await().pollInterval(Duration.ofMillis(1)).until(() -> answers.get() >= 30);
            happens.run();
            return "";
        });
        for (int i = 0; i < 200; i++) {
            Client customer = api.customer();
            int first = i;
            everybody.add(() -> {
                for (int place = 0; place < 8; place++) {
                    int number = (first + 5 * place) % 40;
                    String seat = "ABCD".charAt(number / 10) + "" + (1 + number % 10);
                    Response answer = customer.hold(event, seat);
                    answers.incrementAndGet();
                    if (answer.status() == 201) {
                        return seat;
                    }
                    assertThat(answer.problem(409)).isEqualTo("seats_taken");
                }
                return "";
            });
        }
        return Parallel.run(everybody).stream().filter(seat -> !seat.isEmpty()).toList();
    }

    /** After failures the service does not ask Redis for a moment. */
    private void awaitClaims() {
        await().until(() -> {
            String event = api.onSale(1);
            api.customer().hold(event, "A1").expect(201);
            return claim(event, "A1") > 0;
        });
    }

    private static long claim(String event, String seat) {
        return Long.parseLong(Infrastructure.Redis.command("pttl", key(event, seat)));
    }

    private static String key(String event, String seat) {
        return "seat:{" + event + "}:" + seat;
    }
}
