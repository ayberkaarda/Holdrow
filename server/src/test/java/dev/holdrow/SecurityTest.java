package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class SecurityTest {

    @Autowired
    Api api;

    @Test
    void everybodyMayLookButOnlyCustomersHoldSeats() {
        String event = api.onSale(1);
        api.anybody().get("/v1/events/" + event).expect(200);
        api.anybody().get("/v1/events/" + event + "/seats").expect(200);
        api.anybody().get("/v1/events/" + event + "/availability").expect(200);
        assertThat(api.anybody().hold(event, "A1").problem(401)).isEqualTo("unauthenticated");
        api.anybody().get("/v1/events/" + event + "/holds/mine").expect(401);
        api.anybody().get("/v1/elsewhere").expect(401);
    }

    @Test
    void customersCannotChangeTheCatalog() {
        assertThat(api.customer().post("/v1/venues", Api.hall(1)).problem(403)).isEqualTo("forbidden");
        assertThat(api.customer().post("/v1/events", Map.of()).problem(403)).isEqualTo("forbidden");
        api.anybody().post("/v1/venues", Api.hall(1)).expect(401);
    }

    @Test
    void aTokenMustBeRightInEveryPart() {
        String event = api.onSale(1);
        Map<String, String> wrong = new LinkedHashMap<>();
        wrong.put("signed by somebody else", TestIssuer.token(TestIssuer.key(), claims -> {}));
        wrong.put("another issuer", TestIssuer.token(claims -> claims.issuer("https://elsewhere.test")));
        wrong.put("for another service", TestIssuer.token(claims -> claims.audience("elsewhere")));
        wrong.put(
                "over",
                TestIssuer.token(
                        claims -> claims.expirationTime(Date.from(Instant.now().minusSeconds(120)))));
        wrong.put("without an end", TestIssuer.token(claims -> claims.expirationTime(null)));
        wrong.put("without a subject", TestIssuer.token(claims -> claims.subject(null)));
        wrong.put("a subject that is too long", TestIssuer.token(claims -> claims.subject("x".repeat(201))));
        wrong.forEach((what, token) ->
                assertThat(api.with(token).hold(event, "A1").status()).as(what).isEqualTo(401));
        api.with(TestIssuer.token(claims -> {})).hold(event, "A1").expect(201);
    }
}
