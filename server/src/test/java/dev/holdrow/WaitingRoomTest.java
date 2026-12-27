package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import dev.holdrow.Api.Client;
import dev.holdrow.Api.Response;
import dev.holdrow.line.Line;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

@IntegrationTest
class WaitingRoomTest {

    private static final String SECRET = "another secret that only tests know";

    @Autowired
    Api api;

    @Autowired
    Line line;

    @Test
    void peopleGoInInTheOrderInWhichTheyCame() {
        String event = withRoom(1);
        List<Client> people =
                IntStream.range(0, 3).mapToObj(i -> api.customer()).toList();
        for (Client person : people) {
            assertThat(join(person, event).text("state")).isEqualTo("WAITING");
        }
        line.admit();
        line.admit();
        Response first = place(people.get(0), event);
        assertThat(first.text("state")).isEqualTo("ADMITTED");
        assertThat(first.text("pass")).isNotEmpty();
        assertThat(Instant.parse(first.text("passExpiresAt")))
                .isBetween(Instant.now().plusSeconds(280), Instant.now().plusSeconds(301));
        assertThat(place(people.get(1), event).text("state"))
                .as("one in a minute")
                .isEqualTo("WAITING");
        nextMayGo(event);
        line.admit();
        assertThat(place(people.get(1), event).text("state")).isEqualTo("ADMITTED");
        assertThat(place(people.get(2), event).text("state")).isEqualTo("WAITING");
        // Asking to join again is harmless.
        assertThat(join(people.get(1), event).text("pass"))
                .isEqualTo(place(people.get(1), event).text("pass"));
    }

    @Test
    void everybodySeesTheirPosition() throws Exception {
        String event = withRoom(40);
        close(event);
        List<Callable<Client>> all = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            Client person = api.customer();
            all.add(() -> {
                join(person, event);
                join(person, event);
                return person;
            });
        }
        List<Client> people = Parallel.run(all);
        await().untilAsserted(() -> assertThat(positions(people, event))
                .containsExactlyInAnyOrderElementsOf(
                        IntStream.rangeClosed(1, 100).boxed().toList()));
        Client last = people.stream()
                .filter(person -> position(person, event) == 100)
                .findFirst()
                .orElseThrow();
        Client gone = people.stream()
                .filter(person -> position(person, event) == 50)
                .findFirst()
                .orElseThrow();
        gone.delete("/v1/events/" + event + "/line/mine").expect(204);
        assertThat(place(gone, event).text("state")).isEqualTo("LEFT");
        await().untilAsserted(() -> assertThat(position(last, event)).isEqualTo(99));
        // Who comes back is the last one.
        assertThat(join(gone, event).text("state")).isEqualTo("WAITING");
        await().untilAsserted(() -> assertThat(position(gone, event)).isEqualTo(100));
        assertThat(place(gone, event).body().path("perMinute").asInt()).isEqualTo(40);
    }

    /** Each instance of the service lets people in. Together they must not be faster. */
    @Test
    void severalInstancesKeepThePace() throws Exception {
        String event = withRoom(600);
        List<Client> people =
                IntStream.range(0, 80).mapToObj(i -> api.customer()).toList();
        for (Client person : people) {
            join(person, event);
        }
        Instant begin = Instant.now();
        Callable<Boolean> instance = () -> {
            while (Instant.now().isBefore(begin.plusSeconds(3))) {
                line.admit();
            }
            return true;
        };
        Parallel.run(List.of(instance, instance, instance, instance));
        int admitted = Infrastructure.admin()
                .sql("select count(*) from waiting where event_id = :event::uuid and admitted_at is not null")
                .param("event", event)
                .query(Integer.class)
                .single();
        double seconds = (Instant.now().toEpochMilli() - begin.toEpochMilli()) / 1000.0;
        // Ten in a second, and at most two seconds that were not used before.
        assertThat(admitted).isBetween(28, (int) (10 * (seconds + 2)) + 2);
    }

    @Test
    void seatsNeedAPass() throws Exception {
        String event = withRoom(6_000);
        Client anna = api.customer("anna in line");
        assertThat(hold(anna, event, "", "A1").problem(403)).isEqualTo("pass_required");
        join(anna, event);
        line.admit();
        String pass = place(anna, event).text("pass");
        Client ben = api.customer();
        assertThat(hold(ben, event, pass, "A1").problem(403)).isEqualTo("pass_invalid");
        assertThat(hold(anna, withRoom(1), pass, "A1").problem(403)).isEqualTo("pass_invalid");
        for (String forged : List.of(
                "x",
                "x".repeat(3_000),
                pass.substring(0, pass.length() - 3) + "abc",
                anna.token(),
                new PlainJWT(claims("anna in line", event, 60)).serialize(),
                pass("wrong secret, but it is long enough", "holdrow-pass+jwt", claims("anna in line", event, 60)),
                pass(SECRET, "JWT", claims("anna in line", event, 60)))) {
            assertThat(hold(anna, event, forged, "A1").problem(403)).isEqualTo("pass_invalid");
        }
        assertThat(hold(anna, event, pass(SECRET, "holdrow-pass+jwt", claims("anna in line", event, -1)), "A1")
                        .problem(403))
                .isEqualTo("pass_expired");
        String id = hold(anna, event, pass, "A1").expect(201).text("id");
        // The answer was lost, and in the meantime the pass has expired.
        assertThat(hold(anna, event, "", "A1").expect(200).text("id")).isEqualTo(id);
        assertThat(hold(anna, event, "", "A2").problem(403)).isEqualTo("pass_required");
        // Paying needs no pass.
        anna.pay(id, "ok").expect(202);
    }

    @Test
    void whoDidNotUseThePassGoesToTheEnd() {
        String event = withRoom(6_000);
        Client anna = api.customer();
        join(anna, event);
        line.admit();
        assertThat(place(anna, event).text("state")).isEqualTo("ADMITTED");
        Infrastructure.admin()
                .sql("update waiting set admitted_at = now() - interval '5 minutes' where event_id = :event::uuid")
                .param("event", event)
                .update();
        assertThat(place(anna, event).text("state")).isEqualTo("EXPIRED");
        close(event);
        join(api.customer(), event);
        assertThat(join(anna, event).text("state")).isEqualTo("WAITING");
        await().untilAsserted(() -> assertThat(position(anna, event)).isEqualTo(2));
    }

    @Test
    void nobodyGoesInBeforeTheSaleOpens() {
        String event = api.onSale(
                1,
                Map.of(
                        "admittedPerMinute",
                        60,
                        "saleOpensAt",
                        Instant.now().plusSeconds(3_600).toString()));
        Client anna = api.customer();
        Response place = join(anna, event);
        assertThat(place.body().path("position").asInt()).isEqualTo(1);
        assertThat(place.body().path("waitSeconds").asInt()).isBetween(3_500, 3_601);
        line.admit();
        assertThat(place(anna, event).text("state")).isEqualTo("WAITING");
    }

    @Test
    void nobodyWaitsForASaleThatIsOver() {
        String event = withRoom(1);
        close(event);
        Client anna = api.customer();
        assertThat(join(anna, event).body().path("askAgainSeconds").asInt()).isEqualTo(6);
        Infrastructure.admin()
                .sql("update event set sale_closes_at = now() where id = :event::uuid")
                .param("event", event)
                .update();
        assertThat(anna.post("/v1/events/" + event + "/line", null).problem(409))
                .isEqualTo("sale_closed");
        await().untilAsserted(() -> assertThat(place(anna, event).text("state")).isEqualTo("SALE_CLOSED"));
    }

    @Test
    void requestsAreChecked() {
        String without = api.onSale(1);
        Client anna = api.customer();
        assertThat(anna.post("/v1/events/" + without + "/line", null).problem(409))
                .isEqualTo("no_waiting_room");
        String event = withRoom(1);
        assertThat(anna.get("/v1/events/" + event + "/line/mine").problem(404)).isEqualTo("not_found");
        assertThat(api.anybody().post("/v1/events/" + event + "/line", null).problem(401))
                .isEqualTo("unauthenticated");
        assertThat(api.anybody().get("/v1/events/" + event + "/line/mine").problem(401))
                .isEqualTo("unauthenticated");
        Map<String, Object> wrong = Api.event(without);
        wrong.put("admittedPerMinute", 0);
        assertThat(api.organizer().post("/v1/events", wrong).problem(400)).isEqualTo("invalid_request");
    }

    private String withRoom(int perMinute) {
        return api.onSale(1, Map.of("admittedPerMinute", perMinute));
    }

    /** Nobody goes in for now. */
    private static void close(String event) {
        nextAt(event, "now() + interval '1 hour'");
    }

    private static void nextMayGo(String event) {
        nextAt(event, "now()");
    }

    private static void nextAt(String event, String time) {
        Infrastructure.admin()
                .sql("update waiting_room set next_at = " + time + " where event_id = :event::uuid")
                .param("event", event)
                .update();
    }

    private static Response join(Client customer, String event) {
        return customer.post("/v1/events/" + event + "/line", null).expect(200);
    }

    private static Response place(Client customer, String event) {
        return customer.get("/v1/events/" + event + "/line/mine").expect(200);
    }

    private static int position(Client customer, String event) {
        return place(customer, event).body().path("position").asInt();
    }

    private static List<Integer> positions(List<Client> people, String event) {
        return people.stream().map(person -> position(person, event)).toList();
    }

    private static Response hold(Client customer, String event, String pass, String seat) {
        return customer.send(
                HttpMethod.POST,
                "/v1/events/" + event + "/holds",
                Map.of("seats", List.of(seat)),
                pass.isEmpty() ? Map.of() : Map.of("Holdrow-Pass", pass));
    }

    private static JWTClaimsSet claims(String customer, String event, int seconds) {
        return new JWTClaimsSet.Builder()
                .subject(customer)
                .claim("event", event)
                .expirationTime(Date.from(Instant.now().plusSeconds(seconds)))
                .build();
    }

    private static String pass(String secret, String type, JWTClaimsSet claims) throws Exception {
        SignedJWT pass = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256)
                        .type(new JOSEObjectType(type))
                        .build(),
                claims);
        pass.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        return pass.serialize();
    }
}
