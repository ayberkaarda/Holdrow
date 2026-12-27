package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.holdrow.Api.Client;
import dev.holdrow.domain.PaymentStatus;
import dev.holdrow.payments.PaymentProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Programs that die in the middle, and everything that can go wrong at the same time. */
@IntegrationTest
@Import(CheckoutFailureTest.Dying.class)
class CheckoutFailureTest {

    enum Moment {
        BEFORE_THE_REQUEST,
        AFTER_THE_ANSWER
    }

    @Autowired
    Api api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Deaths deaths;

    /** The worker is gone without a word: nothing tells the database to try again. Only the lease helps. */
    @ParameterizedTest
    @EnumSource(Moment.class)
    void somebodyElseGoesOnAfterADeathWhilePaying(Moment moment) {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        deaths.next(moment);
        String id = anna.pay(hold, "ok").expect(202).text("id");
        assertThat(settled(anna, id)).isEqualTo("CONFIRMED");
        assertThat(deaths.happened(id)).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(Moment.class)
    void somebodyElseGoesOnAfterADeathWhileStopping(Moment moment) {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        String id = anna.pay(hold, "open").expect(202).text("id");
        await().until(() -> FakeProvider.payRequests(id) > 0);
        deaths.nextCancel(id, moment);
        Infrastructure.endHold(hold);
        assertThat(settled(anna, id)).isEqualTo("FAILED");
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(deaths.happened(id)).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(Moment.class)
    void somebodyElseGoesOnAfterADeathWhileRefunding(Moment moment) {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = anna.pay(anna.hold(event, "A1").expect(201).text("id"), "ok")
                .expect(202)
                .text("id");
        assertThat(settled(anna, id)).isEqualTo("CONFIRMED");
        deaths.nextRefund(id, moment);
        anna.post("/v1/purchases/" + id + "/cancel", null).expect(200);
        assertThat(settled(anna, id)).isEqualTo("REFUNDED");
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(deaths.happened(id)).isEqualTo(1);
    }

    /**
     * Many customers for few seats, a provider that fails, forgets and changes its mind, callbacks in between, and holds
     * that end while money is on its way.
     */
    @ParameterizedTest
    @ValueSource(longs = {11, 12})
    void moneyAndTicketsFitWhateverHappens(long seed) throws Exception {
        String event = api.onSale(3);
        Random random = new Random(seed);
        List<Callable<String>> customers = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Client customer = api.customer();
            String first = "AB".charAt(random.nextInt(2)) + "" + (1 + random.nextInt(10));
            boolean holdEnds = random.nextInt(3) == 0;
            boolean callbackComes = random.nextBoolean();
            boolean cancels = random.nextInt(4) == 0;
            customers.add(() -> {
                Api.Response held = customer.hold(event, first);
                if (held.status() != 201) {
                    return "";
                }
                String id = customer.pay(held.text("id"), "random").expect(202).text("id");
                if (holdEnds) {
                    Infrastructure.endHold(held.text("id"));
                }
                if (callbackComes) {
                    PaymentStatus status = FakeProvider.status(id);
                    for (int time = 0; time < 2 && status != PaymentStatus.PENDING; time++) {
                        String body = "{\"paymentId\":\"%s\",\"status\":\"%s\"}".formatted(id, status);
                        api.callback(body, FakeProvider.signature(Instant.now().getEpochSecond(), body))
                                .expect(204);
                    }
                }
                if (cancels) {
                    customer.post("/v1/purchases/" + id + "/cancel", null);
                }
                return id;
            });
        }
        // One who is refused for sure, so that every ending occurs.
        Client refused = api.customer();
        customers.add(() -> refused.pay(refused.hold(event, "C1").expect(201).text("id"), "declined")
                .expect(202)
                .text("id"));
        List<String> purchases =
                Parallel.run(customers).stream().filter(id -> !id.isEmpty()).toList();
        assertThat(purchases).hasSizeGreaterThan(5);
        await().atMost(Duration.ofSeconds(60)).until(() -> count("""
                        select count(*) from purchase
                         where event_id = :event::uuid and state in ('PAYING', 'CANCELLING', 'REFUNDING')
                        """, event) == 0);
        // Some of those who have tickets give them back.
        List<String> confirmed = jdbc.sql(
                        "select customer from purchase where event_id = :event::uuid and state = 'CONFIRMED' order by id")
                .param("event", event)
                .query(String.class)
                .list();
        for (String customer : confirmed.subList(0, confirmed.size() / 2)) {
            Client client = api.customer(customer);
            String id = client.get("/v1/purchases")
                    .body()
                    .path("items")
                    .get(0)
                    .path("id")
                    .asString();
            client.post("/v1/purchases/" + id + "/cancel", null).expect(200);
        }
        await().atMost(Duration.ofSeconds(60)).until(() -> count("""
                        select count(*) from purchase where event_id = :event::uuid and state = 'REFUNDING'
                        """, event) == 0);
        for (String id : purchases) {
            String state = jdbc.sql("select state from purchase where id = :id::uuid")
                    .param("id", id)
                    .query(String.class)
                    .single();
            PaymentStatus money = FakeProvider.status(id);
            switch (state) {
                case "CONFIRMED" -> assertThat(money).isEqualTo(PaymentStatus.SUCCEEDED);
                case "REFUNDED" -> assertThat(money).isEqualTo(PaymentStatus.REFUNDED);
                default -> assertThat(money).isIn(PaymentStatus.DECLINED, PaymentStatus.CANCELLED);
            }
        }
        assertThat(jdbc.sql("select distinct state from purchase where event_id = :event::uuid")
                        .param("event", event)
                        .query(String.class)
                        .list())
                .as("without these endings the test shows little")
                .containsExactlyInAnyOrder("CONFIRMED", "FAILED", "REFUNDED");
        // A sold seat has a valid ticket of a confirmed purchase, and the other way round.
        assertThat(count("""
                        select count(*) from event_seat s
                          full join (select t.event_id, t.seat_id, p.hold_id from ticket t
                                       join purchase p on p.id = t.purchase_id and p.state = 'CONFIRMED'
                                      where t.state = 'VALID') t
                            on t.event_id = s.event_id and t.seat_id = s.seat_id and t.hold_id = s.hold_id
                         where coalesce(s.event_id, t.event_id) = :event::uuid
                           and (s.state is distinct from 'SOLD') is distinct from (t.seat_id is null)
                        """, event)).isZero();
        assertThat(count("""
                        select count(*) from ticket t join purchase p on p.id = t.purchase_id
                         where t.event_id = :event::uuid and t.state = 'VALID' and p.state <> 'CONFIRMED'
                        """, event)).isZero();
    }

    private int count(String sql, String event) {
        return jdbc.sql(sql).param("event", event).query(Integer.class).single();
    }

    private String settled(Client customer, String purchase) {
        return await().dontCatchUncaughtExceptions()
                .atMost(Duration.ofSeconds(30))
                .until(
                        () -> customer.get("/v1/purchases/" + purchase)
                                .expect(200)
                                .text("state"),
                        List.of("CONFIRMED", "FAILED", "REFUNDED")::contains);
    }

    /** Not an exception that anybody handles, so the thread ends right there. */
    static final class Death extends Error {
        Death() {
            super("The program died here", null, false, false);
        }
    }

    /** Which call of the provider is the last one of a worker. */
    static final class Deaths implements PaymentProvider {

        private final PaymentProvider real;
        private final Map<String, Moment> planned = new ConcurrentHashMap<>();
        private final Map<UUID, Integer> happened = new ConcurrentHashMap<>();

        Deaths(PaymentProvider real) {
            this.real = real;
        }

        void next(Moment moment) {
            planned.put("pay", moment);
        }

        void nextCancel(String purchase, Moment moment) {
            planned.put("cancel " + purchase, moment);
        }

        void nextRefund(String purchase, Moment moment) {
            planned.put("refund " + purchase, moment);
        }

        int happened(String purchase) {
            return happened.getOrDefault(UUID.fromString(purchase), 0);
        }

        private PaymentStatus call(String name, UUID payment, Supplier<PaymentStatus> request) {
            Moment moment = planned.remove(name);
            PaymentStatus answer = null;
            if (moment != Moment.BEFORE_THE_REQUEST) {
                try {
                    answer = request.get();
                } catch (RuntimeException e) {
                    // No answer came, so this was not the moment.
                    if (moment != null) {
                        planned.put(name, moment);
                    }
                    throw e;
                }
            }
            if (moment != null) {
                happened.merge(payment, 1, Integer::sum);
                throw new Death();
            }
            return answer;
        }

        @Override
        public PaymentStatus pay(UUID payment, long amountMinor, String currency, String method) {
            return call("pay", payment, () -> real.pay(payment, amountMinor, currency, method));
        }

        @Override
        public PaymentStatus cancel(UUID payment) {
            return call("cancel " + payment, payment, () -> real.cancel(payment));
        }

        @Override
        public PaymentStatus refund(UUID payment) {
            return call("refund " + payment, payment, () -> real.refund(payment));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Dying {
        @Bean
        @Primary
        Deaths deaths(@Qualifier("httpPaymentProvider") PaymentProvider real) {
            return new Deaths(real);
        }
    }
}
