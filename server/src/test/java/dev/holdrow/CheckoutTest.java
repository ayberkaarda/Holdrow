package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import dev.holdrow.domain.PaymentStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@TestPropertySource(properties = "holdrow.holds.strategy=pessimistic")
class CheckoutTest {

    @Autowired
    Api api;

    @Autowired
    JdbcClient jdbc;

    /** Whatever goes wrong on the way, the customer pays once and gets the tickets. */
    @ParameterizedTest
    @ValueSource(strings = {"ok", "lost_answer", "broken_twice"})
    void payingGivesOneTicketForEachSeat(String method) {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1", "A2").expect(201).text("id");
        Response started = anna.pay(hold, method).expect(202);
        assertThat(started.body().path("totalMinor").asLong()).isEqualTo(19_200);
        String id = started.text("id");
        Response bought = settled(anna, id);
        assertThat(bought.text("state")).isEqualTo("CONFIRMED");
        assertThat(bought.body().path("tickets")).hasSize(2);
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(FakeProvider.amount(id)).isEqualTo(19_200);
        assertThat(anna.get("/v1/holds/" + hold).text("state")).isEqualTo("COMPLETED");
        assertThat(available(event).path("sold").toString()).isEqualTo("[\"A1\",\"A2\"]");
        // Again, because the first answer was lost.
        assertThat(anna.pay(hold, method).expect(200).text("id")).isEqualTo(id);
        assertThat(api.customer().hold(event, "A1").problem(409)).isEqualTo("seats_taken");
        assertThat(anna.get("/v1/purchases").body().path("items")).hasSize(1);
        assertThat(api.customer().get("/v1/purchases/" + id).expect(404).text("code"))
                .isEqualTo("not_found");
        assertThat(steps(id)).containsExactly("PAYING", "CONFIRMED");
    }

    @Test
    void afterARefusalTheCustomerCanTryAnotherCard() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        Response refused = settled(anna, anna.pay(hold, "declined").expect(202).text("id"));
        assertThat(refused.text("state")).isEqualTo("FAILED");
        assertThat(refused.text("reason")).isEqualTo("DECLINED");
        assertThat(anna.get("/v1/holds/" + hold).text("state")).isEqualTo("ACTIVE");
        Response bought = settled(anna, anna.pay(hold, "ok").expect(202).text("id"));
        assertThat(bought.text("state")).isEqualTo("CONFIRMED");
    }

    @Test
    void seatsThatAreBeingPaidForCannotBeReleased() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        String id = anna.pay(hold, "open").expect(202).text("id");
        assertThat(anna.delete("/v1/holds/" + hold).problem(409)).isEqualTo("payment_running");
        assertThat(anna.pay(hold, "ok").expect(200).text("id")).isEqualTo(id);
        assertThat(api.customer().pay(hold, "ok").expect(404).text("code")).isEqualTo("not_found");
        FakeProvider.end(id, PaymentStatus.SUCCEEDED);
        assertThat(settled(anna, id).text("state")).isEqualTo("CONFIRMED");
    }

    @Test
    void aPaymentThatIsNotDoneInTimeIsStopped() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        String id = anna.pay(hold, "open").expect(202).text("id");
        Infrastructure.endHold(hold);
        Response failed = settled(anna, id);
        assertThat(failed.text("state")).isEqualTo("FAILED");
        assertThat(failed.text("reason")).isEqualTo("TIME_IS_OVER");
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(anna.get("/v1/holds/" + hold).text("state")).isEqualTo("EXPIRED");
        assertThat(anna.pay(hold, "ok").problem(409)).isEqualTo("hold_ended");
        api.customer().hold(event, "A1").expect(201);
    }

    /** The money came too late. Nobody else has the seat, so there is no reason to disappoint anybody. */
    @Test
    void lateMoneyStillBuysFreeSeats() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = late(anna, event);
        FakeProvider.end(id, PaymentStatus.SUCCEEDED);
        Response bought = settled(anna, id);
        assertThat(bought.text("state")).isEqualTo("CONFIRMED");
        assertThat(bought.text("reason")).as("nothing is missing").isEmpty();
        assertThat(api.customer().hold(event, "A1").problem(409)).isEqualTo("seats_taken");
    }

    /** The provider was away for so long that nobody can use the tickets any more. */
    @Test
    void lateMoneyGoesBackWhenTheDoorsAreOpen() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = late(anna, event);
        openDoors(event);
        FakeProvider.end(id, PaymentStatus.SUCCEEDED);
        Response refunded = settled(anna, id);
        assertThat(refunded.text("state")).isEqualTo("REFUNDED");
        assertThat(refunded.text("reason")).isEqualTo("TIME_IS_OVER");
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(available(event).path("sold")).isEmpty();
    }

    /** The seats are not kept any more, so asking for them again must not look like a hold. */
    @Test
    void whoStillPaysAfterTheEndCannotHoldAgain() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = late(anna, event);
        assertThat(anna.hold(event, "A1", "A2").problem(409)).isEqualTo("payment_running");
        assertThat(anna.hold(event, "A3").problem(409)).isEqualTo("payment_running");
        FakeProvider.end(id, PaymentStatus.DECLINED);
        settled(anna, id);
        anna.hold(event, "A3").expect(201);
    }

    /** Many looks for unfinished purchases happen while the provider thinks. Only the first one gets this purchase. */
    @Test
    void theLeaseKeepsOthersAway() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = anna.pay(anna.hold(event, "A1").expect(201).text("id"), "takes_a_while")
                .expect(202)
                .text("id");
        assertThat(settled(anna, id).text("state")).isEqualTo("CONFIRMED");
        assertThat(FakeProvider.payRequests(id)).isEqualTo(1);
    }

    @Test
    void lateMoneyGoesBackIfSomebodyElseHasOneOfTheSeats() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = late(anna, event);
        api.customer().hold(event, "A2").expect(201);
        FakeProvider.end(id, PaymentStatus.SUCCEEDED);
        Response refunded = settled(anna, id);
        assertThat(refunded.text("state")).isEqualTo("REFUNDED");
        assertThat(refunded.text("reason")).isEqualTo("SEATS_ARE_GONE");
        assertThat(refunded.body().path("tickets")).isEmpty();
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.REFUNDED);
        // The other seat was not lost on the way.
        api.customer().hold(event, "A1").expect(201);
        assertThat(steps(id)).containsExactly("PAYING", "CANCELLING", "REFUNDING", "REFUNDED");
    }

    @Test
    void cancellingGivesTheSeatsAndTheMoneyBack() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        String id = anna.pay(hold, "ok").expect(202).text("id");
        settled(anna, id);
        assertThat(api.customer().post("/v1/purchases/" + id + "/cancel", null).problem(404))
                .isEqualTo("not_found");
        assertThat(anna.post("/v1/purchases/" + id + "/cancel", null)
                        .expect(200)
                        .body()
                        .path("tickets"))
                .isEmpty();
        anna.post("/v1/purchases/" + id + "/cancel", null).expect(200);
        assertThat(settled(anna, id).text("state")).isEqualTo("REFUNDED");
        assertThat(FakeProvider.status(id)).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(anna.pay(hold, "ok").problem(409)).isEqualTo("hold_ended");
        Client ben = api.customer();
        String second = ben.hold(event, "A1").expect(201).text("id");
        assertThat(settled(ben, ben.pay(second, "ok").expect(202).text("id")).text("state"))
                .isEqualTo("CONFIRMED");
    }

    /** The limit counts what was bought before. Tickets that were given back do not count. */
    @Test
    void nobodyGetsMoreTicketsThanAllowedByBuyingTwice() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String first = anna.pay(anna.hold(event, "A1", "A2", "A3").expect(201).text("id"), "ok")
                .expect(202)
                .text("id");
        settled(anna, first);
        assertThat(anna.hold(event, "A4", "A5").problem(409)).isEqualTo("purchase_limit");
        // Nothing is left of the attempt.
        assertThat(anna.get("/v1/events/" + event + "/holds/mine").status()).isEqualTo(404);
        String hold = anna.hold(event, "A4").expect(201).text("id");
        anna.delete("/v1/holds/" + hold).expect(204);
        anna.post("/v1/purchases/" + first + "/cancel", null).expect(200);
        anna.hold(event, "A4", "A5").expect(201);
        api.customer().hold(event, "A6", "A7", "A8", "A9").expect(201);
    }

    @Test
    void ticketsStayValidWhenTheDoorsAreOpen() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = anna.pay(anna.hold(event, "A1").expect(201).text("id"), "ok")
                .expect(202)
                .text("id");
        settled(anna, id);
        openDoors(event);
        assertThat(anna.post("/v1/purchases/" + id + "/cancel", null).problem(409))
                .isEqualTo("too_late");
    }

    /** The provider takes the money of a payment that it had refused, while the customer already pays with another card. */
    @Test
    void moneyThatWasTakenAfterARefusalGoesBack() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        String first = anna.pay(hold, "open").expect(202).text("id");
        callback(first, "DECLINED").expect(204);
        String second = anna.pay(hold, "open").expect(202).text("id");
        FakeProvider.end(first, PaymentStatus.SUCCEEDED);
        callback(first, "SUCCEEDED").expect(204);
        // Old news must not end the refund before the money is back.
        callback(first, "DECLINED").expect(204);
        assertThat(settled(anna, first).text("state")).isEqualTo("REFUNDED");
        assertThat(FakeProvider.status(first)).isEqualTo(PaymentStatus.REFUNDED);
        FakeProvider.end(second, PaymentStatus.SUCCEEDED);
        assertThat(settled(anna, second).text("state")).isEqualTo("CONFIRMED");
    }

    @Test
    void callbacksCanComeTwiceAndNeedASignature() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = anna.pay(anna.hold(event, "A1").expect(201).text("id"), "open")
                .expect(202)
                .text("id");
        String body = body(id, "SUCCEEDED");
        long now = Instant.now().getEpochSecond();
        for (String signature : List.of(
                "",
                "t=" + now + ",v1=" + "0".repeat(64),
                FakeProvider.signature(now, body(id, "DECLINED")),
                FakeProvider.signature(now - 600, body),
                FakeProvider.signature(now + 600, body))) {
            assertThat(api.callback(body, signature).problem(401)).isEqualTo("unauthenticated");
        }
        assertThat(anna.get("/v1/purchases/" + id).text("state")).isEqualTo("PAYING");
        FakeProvider.end(id, PaymentStatus.SUCCEEDED);
        callback(id, "SUCCEEDED").expect(204);
        callback(id, "SUCCEEDED").expect(204);
        callback(id, "DECLINED").expect(204);
        Response bought = anna.get("/v1/purchases/" + id);
        assertThat(bought.text("state")).isEqualTo("CONFIRMED");
        assertThat(bought.body().path("tickets")).hasSize(1);
        callback("00000000-0000-0000-0000-000000000000", "SUCCEEDED").expect(204);
        for (String broken : List.of("{", "[]", "{}", body("x", "SUCCEEDED"), body(id, "LOST"))) {
            assertThat(api.callback(broken, FakeProvider.signature(now, broken)).problem(400))
                    .isEqualTo("invalid_request");
        }
    }

    @Test
    void requestsAreChecked() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String hold = anna.hold(event, "A1").expect(201).text("id");
        assertThat(anna.pay(hold, "4111 1111 1111 1111").problem(400)).isEqualTo("invalid_request");
        assertThat(anna.post("/v1/holds/" + hold + "/purchase", Map.of()).problem(400))
                .isEqualTo("invalid_request");
        assertThat(api.anybody().pay(hold, "ok").problem(401)).isEqualTo("unauthenticated");
        assertThat(api.anybody().get("/v1/purchases").problem(401)).isEqualTo("unauthenticated");
    }

    /** Paid with nobody able to stop it, and the hold is over before the money comes. */
    private String late(Client customer, String event) {
        String hold = customer.hold(event, "A1", "A2").expect(201).text("id");
        String id = customer.pay(hold, "unstoppable").expect(202).text("id");
        await().until(() -> FakeProvider.payRequests(id) > 0);
        Infrastructure.endHold(hold);
        await().until(() -> customer.get("/v1/purchases/" + id).text("state"), state -> state.equals("CANCELLING"));
        return id;
    }

    private static void openDoors(String event) {
        Infrastructure.admin()
                .sql("update event set doors_at = now() - interval '1 minute' where id = :id::uuid")
                .param("id", event)
                .update();
    }

    private Response settled(Client customer, String purchase) {
        return await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> customer.get("/v1/purchases/" + purchase).expect(200),
                        answer -> List.of("CONFIRMED", "FAILED", "REFUNDED").contains(answer.text("state")));
    }

    private Response callback(String payment, String status) {
        String body = body(payment, status);
        return api.callback(body, FakeProvider.signature(Instant.now().getEpochSecond(), body));
    }

    private static String body(String payment, String status) {
        return "{\"paymentId\":\"%s\",\"status\":\"%s\",\"somethingNew\":1}".formatted(payment, status);
    }

    private JsonNode available(String event) {
        return api.anybody().get("/v1/events/" + event + "/availability").body();
    }

    private List<String> steps(String purchase) {
        return jdbc.sql("select state from purchase_step where purchase_id = :id::uuid order by position")
                .param("id", purchase)
                .query(String.class)
                .list();
    }
}
