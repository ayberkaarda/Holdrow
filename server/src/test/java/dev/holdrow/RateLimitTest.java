package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.DockerClientFactory;

/** One request in a second, so that a slow computer does not let more through while the test runs. */
@IntegrationTest
@Import(RedisConnection.class)
@TestPropertySource(
        properties = {
            "holdrow.limits.address.per-second=1",
            "holdrow.limits.address.at-once=60",
            "holdrow.limits.customer.per-second=1",
            "holdrow.limits.customer.at-once=20"
        })
class RateLimitTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    MeterRegistry metrics;

    /** After failures the service counts alone for a moment, and Redis begins anew after that. */
    @BeforeEach
    void redisCounts() {
        await().until(() -> {
            Infrastructure.Redis.command("flushall");
            double before = withoutRedis();
            // One answer is not enough: after an outage only two questions are allowed until both are answered.
            for (int i = 0; i < 10; i++) {
                request("10.0.0.1", "");
            }
            return withoutRedis() == before
                    && Infrastructure.Redis.command("dbsize").equals("1");
        });
    }

    private double withoutRedis() {
        return metrics.get("holdrow.without.redis").counter().count();
    }

    @Test
    void eachCustomerHasALimitWhereverTheyAre() throws Exception {
        String anna = TestIssuer.token("anna limited", "");
        assertThat(allowed(answers(40, i -> request("10.1.0." + i, anna)))).isBetween(20, 25);
        // One is allowed again each second, so the next one is not always refused.
        MockHttpServletResponse refused = request("10.1.1.1", anna);
        for (int i = 0; i < 5 && refused.getStatus() == 200; i++) {
            refused = request("10.1.1.1", anna);
        }
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getContentAsString()).contains("\"rate_limited\"");
        assertThat(Integer.parseInt(refused.getHeader("Retry-After"))).isBetween(1, 21);
        assertThat(request("10.1.1.1", TestIssuer.token("ben limited", "")).getStatus())
                .isEqualTo(200);
    }

    /** Without a token, with one for everybody, or with one that is not valid. */
    @Test
    void eachAddressHasALimitWhoeverItIs() throws Exception {
        assertThat(allowed(answers(
                        120,
                        i -> request(
                                "10.2.0.1",
                                i % 3 == 0 ? "" : i % 3 == 1 ? "made up" : TestIssuer.token("customer " + i, "")))))
                .isBetween(60, 70);
        assertThat(request("10.2.0.2", "").getStatus()).isEqualTo(200);
    }

    @Test
    void aNetworkOfIpv6IsOneAddress() throws Exception {
        assertThat(allowed(answers(100, i -> request("2001:db8:1:2:" + Integer.toHexString(i + 1) + "::1", ""))))
                .isBetween(60, 70);
        assertThat(request("2001:db8:1:3::1", "").getStatus()).isEqualTo(200);
    }

    @Test
    void eachInstanceCountsAloneWithoutRedis() throws Exception {
        var docker = DockerClientFactory.instance().client();
        String redis = Infrastructure.Redis.CONTAINER.getContainerId();
        docker.pauseContainerCmd(redis).exec();
        try {
            // A few more, because some were counted by Redis before it stopped answering.
            assertThat(allowed(answers(150, i -> request("10.3.0.1", "")))).isBetween(60, 75);
        } finally {
            docker.unpauseContainerCmd(redis).exec();
        }
    }

    /** Many payments end at the same time, and all of the news comes from one address. */
    @Test
    void thePaymentProviderHasNoLimit() throws Exception {
        List<Integer> answers = answers(100, i -> {
            MockHttpServletRequestBuilder callback = MockMvcRequestBuilders.post("/v1/payment-callbacks")
                    .contentType("application/json")
                    .content("{}")
                    .with(request -> {
                        request.setRemoteAddr("10.4.0.1");
                        return request;
                    });
            return mvc.perform(callback).andReturn().getResponse();
        });
        assertThat(answers).containsOnly(401);
    }

    /** Checking a token costs time, also where none is needed. */
    @Test
    void tokensThatAreMadeUpAreLimitedEverywhere() throws Exception {
        for (String path : List.of("/v1/payment-callbacks", "/actuator/health")) {
            String address = path.startsWith("/v1") ? "10.5.0.1" : "10.5.0.2";
            assertThat(allowed(answers(
                            100,
                            i -> mvc.perform(MockMvcRequestBuilders.post(path)
                                            .header("Authorization", "Bearer made.up.token")
                                            .with(sent -> {
                                                sent.setRemoteAddr(address);
                                                return sent;
                                            }))
                                    .andReturn()
                                    .getResponse())))
                    .isBetween(60, 70);
        }
    }

    private interface Attempt {
        MockHttpServletResponse send(int number) throws Exception;
    }

    private static List<Integer> answers(int number, Attempt attempt) throws Exception {
        List<Callable<Integer>> all = new ArrayList<>();
        for (int i = 0; i < number; i++) {
            int one = i;
            all.add(() -> attempt.send(one).getStatus());
        }
        return Parallel.run(all);
    }

    private static int allowed(List<Integer> answers) {
        assertThat(answers).contains(429);
        return (int) answers.stream().filter(status -> status != 429).count();
    }

    private MockHttpServletResponse request(String address, String token) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get("/v1/events")
                .with(sent -> {
                    sent.setRemoteAddr(address);
                    return sent;
                });
        Stream.of(token).filter(t -> !t.isEmpty()).forEach(t -> request.header("Authorization", "Bearer " + t));
        return mvc.perform(request).andReturn().getResponse();
    }
}
