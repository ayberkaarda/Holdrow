package dev.holdrow;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.holdrow.domain.PaymentStatus;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A payment provider that does what a test wants, over real HTTP. It knows how every payment really ended, so tests can
 * compare that with the tickets.
 */
final class FakeProvider {

    static final String SECRET = "a secret that only tests know, 32+";

    private static final JsonMapper JSON = new JsonMapper();
    private static final Map<UUID, Payment> PAYMENTS = new ConcurrentHashMap<>();
    private static final HttpServer SERVER = serve();

    private FakeProvider() {}

    /** All access while it is locked. */
    static final class Payment {
        String method = "";
        long amount;
        PaymentStatus status = PaymentStatus.PENDING;
        int payRequests;
        int refundRequests;
    }

    static String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    static PaymentStatus status(String payment) {
        Payment known = payment(UUID.fromString(payment));
        synchronized (known) {
            return known.status;
        }
    }

    static long amount(String payment) {
        Payment known = payment(UUID.fromString(payment));
        synchronized (known) {
            return known.amount;
        }
    }

    static int payRequests(String payment) {
        Payment known = payment(UUID.fromString(payment));
        synchronized (known) {
            return known.payRequests;
        }
    }

    /** An open payment ends. */
    static PaymentStatus end(String payment, PaymentStatus status) {
        return end(payment(UUID.fromString(payment)), status);
    }

    static String signature(long seconds, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "t=" + seconds + ",v1="
                    + HexFormat.of().formatHex(mac.doFinal((seconds + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Payment payment(UUID id) {
        return PAYMENTS.computeIfAbsent(id, unknown -> new Payment());
    }

    private static PaymentStatus end(Payment payment, PaymentStatus status) {
        synchronized (payment) {
            if (payment.status == PaymentStatus.PENDING) {
                payment.status = status;
            }
            return payment.status;
        }
    }

    /** What to answer, or null for no answer at all. */
    private static PaymentStatus answer(String[] path, JsonNode body) {
        if (path.length == 2) {
            Payment payment = payment(UUID.fromString(body.path("id").asString()));
            synchronized (payment) {
                payment.method = body.path("method").asString();
                payment.amount = body.path("amountMinor").asLong();
                payment.payRequests++;
                return pay(payment);
            }
        }
        Payment payment = payment(UUID.fromString(path[2]));
        synchronized (payment) {
            return path[3].equals("cancel") ? cancel(payment) : refund(payment);
        }
    }

    private static PaymentStatus pay(Payment payment) {
        return switch (payment.method) {
            case "ok" -> end(payment, PaymentStatus.SUCCEEDED);
            case "declined" -> end(payment, PaymentStatus.DECLINED);
            // The test decides when it ends. Only the first of them can be cancelled.
            case "open", "unstoppable" -> payment.status;
            case "takes_a_while" -> {
                try {
                    Thread.sleep(700);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                yield end(payment, PaymentStatus.SUCCEEDED);
            }
            case "lost_answer" -> {
                PaymentStatus paid = end(payment, PaymentStatus.SUCCEEDED);
                yield payment.payRequests == 1 ? null : paid;
            }
            case "broken_twice" -> payment.payRequests <= 2 ? null : end(payment, PaymentStatus.SUCCEEDED);
            case "random" ->
                switch (ThreadLocalRandom.current().nextInt(8)) {
                    case 0, 1 -> null;
                    case 2 -> {
                        end(payment, PaymentStatus.SUCCEEDED);
                        yield null;
                    }
                    case 3 -> payment.status;
                    case 4 -> end(payment, PaymentStatus.DECLINED);
                    default -> end(payment, PaymentStatus.SUCCEEDED);
                };
            default -> throw new IllegalArgumentException(payment.method);
        };
    }

    private static PaymentStatus cancel(Payment payment) {
        return switch (payment.method) {
            case "unstoppable" -> payment.status;
            case "random" ->
                switch (ThreadLocalRandom.current().nextInt(4)) {
                    case 0 -> null;
                    case 1 -> payment.status;
                    case 2 -> end(payment, PaymentStatus.SUCCEEDED);
                    default -> end(payment, PaymentStatus.CANCELLED);
                };
            default -> end(payment, PaymentStatus.CANCELLED);
        };
    }

    private static PaymentStatus refund(Payment payment) {
        payment.refundRequests++;
        if (payment.status == PaymentStatus.SUCCEEDED) {
            payment.status = PaymentStatus.REFUNDED;
        }
        // The first answer is always lost.
        return payment.refundRequests == 1 ? null : payment.status;
    }

    private static HttpServer serve() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/payments", FakeProvider::handle);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] request = exchange.getRequestBody().readAllBytes();
            PaymentStatus status = answer(
                    exchange.getRequestURI().getPath().split("/"),
                    request.length == 0 ? JSON.nullNode() : JSON.readTree(request));
            if (status == null) {
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            byte[] answer = "{\"id\":\"x\",\"status\":\"%s\",\"somethingNew\":{\"a\":[1]}}"
                    .formatted(status)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
        }
    }
}
