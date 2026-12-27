package dev.holdrow;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the HTTP API the way a client does. */
@TestComponent
public class Api {

    private final MockMvcTester mvc;
    private final JsonMapper json;

    Api(MockMvc mvc, JsonMapper json) {
        this.mvc = MockMvcTester.create(mvc);
        this.json = json;
    }

    public record Response(int status, JsonNode body) {

        public Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError("Expected %d but got %d: %s".formatted(expected, status, body));
            }
            return this;
        }

        public String text(String field) {
            return body.path(field).asString("");
        }

        /** Expects a problem and returns its code. */
        public String problem(int expected) {
            return expect(expected).text("code");
        }
    }

    /** Somebody without a token. */
    public Client anybody() {
        return new Client("");
    }

    /** With a token of the identity provider. */
    public Client customer(String name) {
        return new Client(TestIssuer.token(name, ""));
    }

    /** Somebody whom no other test knows. */
    public Client customer() {
        return customer("customer " + UUID.randomUUID());
    }

    public Client organizer() {
        return new Client(TestIssuer.token("organizer", "catalog:write"));
    }

    public Client with(String token) {
        return new Client(token);
    }

    /** One section with rows of ten seats: A1 to A10, B1 to B10 and so on. */
    public static Map<String, Object> hall(int rows) {
        List<Map<String, Object>> seats = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            for (int number = 1; number <= 10; number++) {
                String name = String.valueOf((char) ('A' + row));
                seats.add(Map.of(
                        "id",
                        name + number,
                        "section",
                        row == 0 ? "front" : "stalls",
                        "row",
                        name,
                        "number",
                        number,
                        "x",
                        number * 26,
                        "y",
                        row * 30,
                        "angle",
                        0));
            }
        }
        return Map.of("name", "Vester Hall", "city", "Norrhaven", "seats", seats);
    }

    /** An event on sale now in a hall of its own. The front costs 96 euros, the rest 72. */
    public static Map<String, Object> event(String venue) {
        Instant now = Instant.now();
        return new HashMap<>(Map.of(
                "venueId",
                venue,
                "name",
                "Tevren",
                "doorsAt",
                now.plus(Duration.ofDays(30)).toString(),
                "startsAt",
                now.plus(Duration.ofDays(30).plusHours(1)).toString(),
                "saleOpensAt",
                now.minus(Duration.ofHours(1)).toString(),
                "saleClosesAt",
                now.plus(Duration.ofDays(30)).toString(),
                "seatsPerCustomer",
                4,
                "holdSeconds",
                480,
                "currency",
                "EUR",
                "categories",
                List.of(category("Front stalls", 9_600, "front"), category("Stalls", 7_200, "stalls"))));
    }

    static Map<String, Object> category(String name, long amountMinor, String... sections) {
        return Map.of("name", name, "amountMinor", amountMinor, "sections", List.of(sections));
    }

    /** Creates {@link #event} with {@link #hall} and returns its ID. */
    public String onSale(int rows, Map<String, ?> changes) {
        Client organizer = organizer();
        Map<String, Object> event =
                event(organizer.post("/v1/venues", hall(rows)).expect(201).text("id"));
        if (rows == 1) {
            event.put("categories", List.of(category("Front stalls", 9_600, "front")));
        }
        event.putAll(changes);
        return organizer.post("/v1/events", event).expect(201).text("id");
    }

    public String onSale(int rows) {
        return onSale(rows, Map.of());
    }

    /** From the payment provider. */
    public Response callback(String body, String signature) {
        return anybody().send(HttpMethod.POST, "/v1/payment-callbacks", body, Map.of("Holdrow-Signature", signature));
    }

    public final class Client {

        private final String token;

        private Client(String token) {
            this.token = token;
        }

        public String token() {
            return token;
        }

        public Response send(HttpMethod method, String path, Object body) {
            return send(method, path, body, Map.of());
        }

        Response send(HttpMethod method, String path, Object body, Map<String, String> headers) {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, URI.create(path));
            headers.forEach(request::header);
            if (!token.isEmpty()) {
                request.header("Authorization", "Bearer " + token);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON)
                        .content(body instanceof String text ? text : json.writeValueAsString(body));
            }
            MvcTestResult result = mvc.perform(request);
            if (result.getUnresolvedException() != null) {
                throw new AssertionError(result.getUnresolvedException());
            }
            byte[] content = result.getResponse().getContentAsByteArray();
            return new Response(
                    result.getResponse().getStatus(), content.length == 0 ? json.nullNode() : json.readTree(content));
        }

        public Response get(String path) {
            return send(HttpMethod.GET, path, null);
        }

        public Response post(String path, Object body) {
            return send(HttpMethod.POST, path, body);
        }

        public Response delete(String path) {
            return send(HttpMethod.DELETE, path, null);
        }

        public Response pay(String hold, String method) {
            return post("/v1/holds/" + hold + "/purchase", Map.of("paymentMethod", method));
        }

        public Response hold(String event, String... seats) {
            return post("/v1/events/" + event + "/holds", Map.of("seats", List.of(seats)));
        }
    }
}
