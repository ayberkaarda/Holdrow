package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class CatalogTest {

    @Autowired
    Api api;

    @Test
    void anEventShowsItsSeatsAndPrices() {
        String id = api.onSale(3);
        Client anybody = api.anybody();
        JsonNode event = anybody.get("/v1/events/" + id).expect(200).body();
        assertThat(event.path("saleState").asString()).isEqualTo("OPEN");
        assertThat(event.at("/venue/name").asString()).isEqualTo("Vester Hall");
        assertThat(event.at("/categories/0/name").asString()).isEqualTo("Front stalls");
        assertThat(event.at("/categories/1/amountMinor").asLong()).isEqualTo(7_200);

        JsonNode seats =
                anybody.get("/v1/events/" + id + "/seats").expect(200).body().path("seats");
        assertThat(seats).hasSize(30);
        assertThat(seats.path(0).path("category").asString()).isEqualTo("Front stalls");
        JsonNode availability =
                anybody.get("/v1/events/" + id + "/availability").expect(200).body();
        assertThat(availability.path("held").isEmpty()).isTrue();
        assertThat(availability.path("sold").isEmpty()).isTrue();
        assertThat(anybody.get("/v1/events?limit=200").expect(200).body().toString())
                .contains(id);
    }

    @Test
    void seatsWithoutAPriceAreNotOnSale() {
        String id = api.onSale(
                2,
                Map.of("categories", List.of(Map.of("name", "All", "amountMinor", 1, "sections", List.of("front")))));
        assertThat(api.anybody().get("/v1/events/" + id + "/seats").body().path("seats"))
                .hasSize(10);
        Response refused = api.customer().hold(id, "A1", "B1");
        assertThat(refused.problem(422)).isEqualTo("unknown_seats");
        assertThat(refused.body().path("seats").toString()).isEqualTo("[\"B1\"]");
    }

    @Test
    void refusesWhatMakesNoSense() {
        Client organizer = api.organizer();
        Map<String, Object> hall = new HashMap<>(Api.hall(1));
        String venue = organizer.post("/v1/venues", hall).expect(201).text("id");
        List<?> seats = (List<?>) hall.get("seats");
        hall.put("seats", List.of(seats.getFirst(), seats.getFirst()));
        assertThat(organizer.post("/v1/venues", hall).problem(422)).isEqualTo("duplicate_seat");
        hall.put("seats", List.of());
        assertThat(organizer.post("/v1/venues", hall).problem(400)).isEqualTo("invalid_request");
        assertThat(organizer
                        .post("/v1/venues", Map.of("name", "a\u0000b", "city", "x", "seats", seats))
                        .problem(400))
                .isEqualTo("invalid_request");

        Map<String, Object> front = Map.of("name", "One", "amountMinor", 1, "sections", List.of("front"));
        Map<String, Map<String, Object>> wrong = Map.of(
                "unknown_section",
                        Map.of(
                                "categories",
                                List.of(Map.of("name", "One", "amountMinor", 1, "sections", List.of("roof")))),
                "duplicate_category", Map.of("categories", List.of(front, front)),
                "duplicate_section",
                        Map.of(
                                "categories",
                                List.of(front, Map.of("name", "Two", "amountMinor", 1, "sections", List.of("front")))),
                "invalid_times",
                        Map.of(
                                "saleClosesAt",
                                Instant.now().plus(Duration.ofDays(60)).toString()),
                "not_found", Map.of("venueId", UUID.randomUUID().toString()));
        wrong.forEach((code, change) -> {
            Map<String, Object> event = Api.event(venue);
            event.putAll(change);
            assertThat(organizer.post("/v1/events", event).text("code"))
                    .as(code)
                    .isEqualTo(code);
        });
        for (Map<String, String> times : List.of(
                Map.of("startsAt", "+99999-01-01T00:00:00Z"),
                Map.of("doorsAt", "-5000-01-01T00:00:00Z"),
                Map.of(
                        "saleOpensAt",
                        "2027-01-01T00:00:00.000000100Z",
                        "saleClosesAt",
                        "2027-01-01T00:00:00.000000900Z"))) {
            Map<String, Object> event = Api.event(venue);
            event.putAll(times);
            assertThat(organizer.post("/v1/events", event).problem(422)).isEqualTo("invalid_times");
        }
        assertThat(api.customer().hold(venue, "x".repeat(70_000)).problem(413)).isEqualTo("body_too_large");
        assertThat(api.anybody().get("/v1/events/" + UUID.randomUUID()).problem(404))
                .isEqualTo("not_found");
        api.anybody().get("/v1/events/" + UUID.randomUUID() + "/seats").expect(404);
        api.anybody().get("/v1/events/" + UUID.randomUUID() + "/availability").expect(404);
    }
}
