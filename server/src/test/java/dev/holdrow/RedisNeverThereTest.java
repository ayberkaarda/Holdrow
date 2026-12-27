package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import dev.holdrow.Api.Client;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service starts while Redis takes connections but never answers. Waiting for it one after another would take long. */
@IntegrationTest
class RedisNeverThereTest {

    private static final ServerSocket SILENT = open();

    @Autowired
    Api api;

    private static ServerSocket open() {
        try {
            return new ServerSocket(0, 500, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("holdrow.holds.strategy", () -> "redis");
        registry.add("spring.data.redis.url", () -> "redis://127.0.0.1:" + SILENT.getLocalPort());
    }

    @AfterAll
    static void close() throws IOException {
        SILENT.close();
    }

    @Test
    void nobodyWaitsInLineForRedis() {
        String event = api.onSale(4);
        List<Callable<Integer>> customers = IntStream.range(0, 200)
                .<Callable<Integer>>mapToObj(i -> {
                    Client customer = api.customer();
                    String seat = "ABCD".charAt(i / 10 % 4) + "" + (1 + i % 10);
                    return () -> customer.hold(event, seat).status();
                })
                .toList();
        List<Integer> answers = assertTimeout(Duration.ofSeconds(15), () -> Parallel.run(customers));
        assertThat(answers).containsOnly(201, 409);
        assertThat(answers).filteredOn(status -> status == 201).hasSize(40);
    }
}
