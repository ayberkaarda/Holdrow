package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.holdrow.Api.Client;
import dev.holdrow.domain.PaymentStatus;
import dev.holdrow.operations.Backlog;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class BacklogTest {

    @Autowired
    Api api;

    @Autowired
    Backlog backlog;

    @Autowired
    MeterRegistry metrics;

    @Test
    void showsWhatIsStuck() {
        String event = api.onSale(1);
        Client anna = api.customer();
        // The provider does not say how it ended.
        String id = anna.pay(anna.hold(event, "A1").expect(201).text("id"), "open")
                .expect(202)
                .text("id");
        await().until(() -> FakeProvider.payRequests(id) > 0);
        // The age is that of the step and not of the purchase, which may be from last year if it is refunded.
        Infrastructure.admin()
                .sql("update purchase_step set at = now() - interval '10 minutes' where purchase_id = :id::uuid")
                .param("id", id)
                .update();
        String room = api.onSale(1, Map.of("admittedPerMinute", 1));
        anna.post("/v1/events/" + room + "/line", null).expect(200);
        backlog.measure();
        // Other tests in the same database may have left something behind, but nothing that old.
        assertThat(value("holdrow.purchases.unfinished")).isPositive();
        assertThat(value("holdrow.purchases.unfinished.age")).isBetween(600.0, 660.0);
        assertThat(value("holdrow.line.waiting")).isPositive();
        assertThat(value("holdrow.events.unpublished")).isNotNaN();

        FakeProvider.end(id, PaymentStatus.SUCCEEDED);
        await().untilAsserted(() ->
                assertThat(anna.get("/v1/purchases/" + id).text("state")).isEqualTo("CONFIRMED"));
        backlog.measure();
        assertThat(value("holdrow.purchases.unfinished.age")).isLessThan(600);
    }

    private double value(String gauge) {
        return metrics.get(gauge).gauge().value();
    }
}
