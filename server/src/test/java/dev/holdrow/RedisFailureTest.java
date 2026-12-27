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

    /** The service died after it had asked Redis. The seat is blocked for seconds, not for as long as a hold lasts. */
    @Test
    void anUnfinishedClaimEndsSoon() {
        awaitClaims();
        String event = api.onSale(1);
        // Fails after the claim: the customer has another hold.
        Client anna = api.customer();
        anna.hold(event, "A1").expect(201);
        assertThat(anna.hold(event, "A2").problem(409)).isEqualTo("hold_exists");
        assertThat(claim(event, "A2")).as("given back at once").isEqualTo(-2);
        assertThat(claim(event, "A1")).as("as long as the hold").isBetween(400_000L, 480_000L);
        Infrastructure.Redis.command("set", key(event, "A3"), "somebody:who died", "PX", "10000");
        Client ben = api.customer();
        assertThat(ben.hold(event, "A3").problem(409)).isEqualTo("seats_taken");
        Infrastructure.Redis.command("pexpire", key(event, "A3"), "0");
        ben.hold(event, "A3").expect(201);
    }

    @Test
    void releasedSeatsAreFreeForOthersAtOnce() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1", "A2").expect(201).text("id");
        anna.delete("/v1/holds/" + hold).expect(204);
        api.customer().hold(event, "A2").expect(201);
    }

    /** 200 customers, five for each of 40 seats. Something happens to Redis in the middle. */
    private List<String> race(String event, Runnable happens) throws Exception {
        List<Callable<Response>> customers = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            Client customer = api.customer();
            String seat = "ABCD".charAt(i / 10 % 4) + "" + (1 + i % 10);
            int number = i;
            customers.add(() -> {
                if (number == 100) {
                    happens.run();
                }
                return customer.hold(event, seat);
            });
        }
        List<String> held = new ArrayList<>();
        for (Response answer : Parallel.run(customers)) {
            if (answer.status() == 201) {
                held.add(answer.body().path("seats").get(0).path("id").asString());
            } else {
                assertThat(answer.problem(409)).isEqualTo("seats_taken");
            }
        }
        return held;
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
