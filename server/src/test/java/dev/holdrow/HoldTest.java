package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import dev.holdrow.holds.HoldExpiry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@TestPropertySource(properties = "holdrow.holds.strategy=pessimistic")
class HoldTest {

    @Autowired
    Api api;

    @Autowired
    HoldExpiry expiry;

    @Autowired
    JdbcClient jdbc;

    private String held(String event) {
        return api.anybody()
                .get("/v1/events/" + event + "/availability")
                .expect(200)
                .body()
                .path("held")
                .toString();
    }

    @Test
    void seatsAreHeldTogetherAndGivenBackTogether() {
        String event = api.onSale(2);
        Client anna = api.customer();
        JsonNode hold = anna.hold(event, "B2", "A1").expect(201).body();
        assertThat(hold.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(hold.path("totalMinor").asLong()).isEqualTo(9_600 + 7_200);
        assertThat(Duration.between(
                        Instant.parse(hold.path("now").asString()),
                        Instant.parse(hold.path("expiresAt").asString())))
                .isBetween(Duration.ofSeconds(470), Duration.ofSeconds(480));
        assertThat(held(event)).isEqualTo("[\"A1\",\"B2\"]");
        assertThat(anna.get("/v1/events/" + event + "/holds/mine").text("id"))
                .isEqualTo(hold.path("id").asString());

        String path = "/v1/holds/" + hold.path("id").asString();
        anna.delete(path).expect(204);
        anna.delete(path).expect(204);
        assertThat(held(event)).isEqualTo("[]");
        assertThat(anna.get(path).text("state")).isEqualTo("RELEASED");
        assertThat(anna.get("/v1/events/" + event + "/holds/mine").problem(404)).isEqualTo("not_found");
        api.customer().hold(event, "A1").expect(201);
    }

    /** The shop shows which seat was lost, and the others can still be had. */
    @Test
    void oneTakenSeatRefusesAllAndIsNamed() {
        String event = api.onSale(2);
        api.customer().hold(event, "B5").expect(201);
        Client anna = api.customer();
        Response refused = anna.hold(event, "B4", "B5", "B6");
        assertThat(refused.problem(409)).isEqualTo("seats_taken");
        assertThat(refused.body().path("seats").toString()).isEqualTo("[\"B5\"]");
        assertThat(held(event)).isEqualTo("[\"B5\"]");
        anna.hold(event, "B4", "B6").expect(201);
    }

    @Test
    void askingAgainIsTheSameHoldAndNotASecondOne() {
        String event = api.onSale(2);
        Client anna = api.customer();
        String id = anna.hold(event, "A1", "A2").expect(201).text("id");
        assertThat(anna.hold(event, "A2", "A1").expect(200).text("id")).isEqualTo(id);
        assertThat(anna.hold(event, "A3").problem(409)).isEqualTo("hold_exists");
        assertThat(held(event)).isEqualTo("[\"A1\",\"A2\"]");
    }

    @Test
    void nobodyCanHoldMoreThanTheLimit() {
        String event = api.onSale(1);
        assertThat(api.customer().hold(event, "A1", "A2", "A3", "A4", "A5").problem(422))
                .isEqualTo("too_many_seats");
        api.customer().hold(event, "A1", "A2", "A3", "A4").expect(201);
        api.customer()
                .post("/v1/events/" + event + "/holds", Map.of("seats", new String[0]))
                .expect(400);
        api.customer().hold(event, "a b").expect(400);
    }

    @Test
    void seatsCanOnlyBeHeldDuringTheSale() {
        Instant now = Instant.now();
        String later =
                api.onSale(1, Map.of("saleOpensAt", now.plus(Duration.ofDays(1)).toString()));
        assertThat(api.customer().hold(later, "A1").problem(409)).isEqualTo("sale_not_open");
        String over = api.onSale(
                1,
                Map.of(
                        "saleOpensAt", now.minus(Duration.ofDays(2)).toString(),
                        "saleClosesAt", now.minus(Duration.ofDays(1)).toString()));
        assertThat(api.customer().hold(over, "A1").problem(409)).isEqualTo("sale_closed");
    }

    @Test
    void theHoldOfSomebodyElseCannotBeSeenOrEnded() {
        String event = api.onSale(1);
        String path =
                "/v1/holds/" + api.customer().hold(event, "A1").expect(201).text("id");
        api.customer().get(path).expect(404);
        api.customer().delete(path).expect(404);
        assertThat(held(event)).isEqualTo("[\"A1\"]");
    }

    /** The regular run does not happen here: another customer takes the seats without waiting for it. */
    @Test
    void aHoldKeepsNothingAfterItsLastMoment() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String path = "/v1/holds/" + anna.hold(event, "A1", "A2").expect(201).text("id");
        Infrastructure.endHold(path.substring(path.lastIndexOf('/') + 1));
        assertThat(held(event)).isEqualTo("[]");
        api.customer().hold(event, "A2", "A3").expect(201);
        assertThat(anna.get(path).text("state")).isEqualTo("EXPIRED");
        anna.delete(path).expect(204);
        assertThat(anna.get(path).text("state")).isEqualTo("EXPIRED");
        assertThat(held(event)).isEqualTo("[\"A2\",\"A3\"]");
        // The end of the old hold is no reason to refuse a new one.
        anna.hold(event, "A1").expect(201);
    }

    /** The old hold is tidied up when some of its seats belong to somebody else already. */
    @Test
    void tidyingUpLeavesTheSeatsOfOthersAlone() {
        String event = api.onSale(1);
        String anna = api.customer().hold(event, "A1", "A2").expect(201).text("id");
        String current = api.customer().hold(event, "A5").expect(201).text("id");
        Infrastructure.endHold(anna);
        String ben = api.customer().hold(event, "A2").expect(201).text("id");
        expiry.run();
        assertThat(state(anna)).isEqualTo("EXPIRED");
        assertThat(state(current)).isEqualTo("ACTIVE");
        assertThat(held(event)).isEqualTo("[\"A2\",\"A5\"]");
        assertThat(jdbc.sql(
                                "select hold_id::text from event_seat where event_id = :event::uuid and hold_id is not null")
                        .param("event", event)
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(ben, current);
    }

    /** The answer was lost, and the sale closed before the customer asked again. */
    @Test
    void askingAgainAfterTheSaleStillGivesTheHold() {
        String event = api.onSale(1);
        Client anna = api.customer();
        String id = anna.hold(event, "A1").expect(201).text("id");
        Infrastructure.admin()
                .sql("update event set sale_closes_at = now() - interval '1 second' where id = :id::uuid")
                .param("id", event)
                .update();
        assertThat(anna.hold(event, "A1").expect(200).text("id")).isEqualTo(id);
        assertThat(api.customer().hold(event, "A2").problem(409)).isEqualTo("sale_closed");
    }

    private String state(String hold) {
        return jdbc.sql("select state from seat_hold where id = :id::uuid")
                .param("id", hold)
                .query(String.class)
                .single();
    }

    /** What a mistake in the service could try. */
    @Test
    void theDatabaseRefusesASecondOwner() {
        String event = api.onSale(1);
        String anna = api.customer().hold(event, "A1").expect(201).text("id");
        String ben = api.customer().hold(event, "A2").expect(201).text("id");
        String other = api.onSale(1);
        Map<String, String> refused = new LinkedHashMap<>();
        // The seat of somebody else, with and without the right end.
        refused.put(
                "update event_seat set hold_id = '%2$s', held_until = (select expires_at from seat_hold"
                        + " where id = '%2$s') where event_id = '%3$s' and seat_id = 'A1'",
                "23001");
        refused.put(
                "update event_seat set state = 'AVAILABLE', hold_id = null, held_until = null"
                        + " where hold_id = '%1$s'",
                "23001");
        refused.put("update event_seat set held_until = held_until + interval '1 day' where hold_id = '%1$s'", "23001");
        refused.put(
                "insert into event_seat (event_id, seat_id, venue_id, category) select event_id, seat_id, venue_id,"
                        + " category from event_seat where event_id = '%3$s' and seat_id = 'A1'",
                "23505");
        // The hold of another event.
        refused.put(
                "update event_seat set state = 'HELD', hold_id = '%1$s', held_until = (select expires_at"
                        + " from seat_hold where id = '%1$s') where event_id = '%4$s' and seat_id = 'A1'",
                "23503");
        refused.put("update event_seat set state = 'AVAILABLE' where hold_id = '%1$s'", "23514");
        // A second active hold of the same customer.
        refused.put(
                "insert into seat_hold (event_id, customer, expires_at)"
                        + " select event_id, customer, expires_at from seat_hold where id = '%1$s'",
                "23505");
        for (String forbidden : List.of(
                "delete from seat_hold",
                "delete from event_seat",
                "update seat_hold set expires_at = expires_at + interval '1 day'",
                "update price_category set amount_minor = 1")) {
            refused.put(forbidden, "42501");
        }
        refused.forEach((statement, state) -> assertThatThrownBy(() ->
                        jdbc.sql(statement.formatted(anna, ben, event, other)).update())
                .as(statement)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(state)));
        Client carla = api.customer();
        String sold = carla.hold(event, "A9").expect(201).text("id");
        String purchase = carla.pay(sold, "ok").expect(202).text("id");
        await().until(() -> carla.get("/v1/purchases/" + purchase).text("state").equals("CONFIRMED"));
        assertThatThrownBy(() -> jdbc.sql(
                                "update event_seat set state = 'AVAILABLE', hold_id = null where hold_id = :id::uuid")
                        .param("id", sold)
                        .update())
                .rootCause()
                .hasMessageContaining("seat A9 is sold");
    }
}
