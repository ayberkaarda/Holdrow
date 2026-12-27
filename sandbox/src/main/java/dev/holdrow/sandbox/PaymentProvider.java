package dev.holdrow.sandbox;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Moves no money. How a payment goes depends on its method:
 *
 * <ul>
 *   <li>{@code card_ok}: succeeds at once
 *   <li>{@code card_declined}: is refused at once
 *   <li>{@code card_slow}: succeeds after three seconds, unless it is cancelled before
 *   <li>{@code card_late_600}: succeeds after 600 seconds, and nobody can stop it
 *   <li>{@code card_timeout}: succeeds at once, but the first answer takes longer than anybody waits
 *   <li>{@code card_broken}: the first two requests fail and do nothing
 *   <li>everything else is refused
 * </ul>
 *
 * The result of every payment is also sent as a callback, twice.
 */
@RestController
class PaymentProvider {

    enum Status {
        PENDING,
        SUCCEEDED,
        DECLINED,
        CANCELLED,
        REFUNDED
    }

    record Pay(
            @NotNull UUID id,
            @PositiveOrZero long amountMinor,
            @NotBlank String currency,
            @NotBlank String method) {}

    record Payment(
            UUID id,
            Status status,
            long amountMinor,
            @Nullable String currency,
            @Nullable String method,
            int requests) {

        Payment with(Status changed) {
            return new Payment(id, changed, amountMinor, currency, method, requests);
        }
    }

    private static final Duration SLOW = Duration.ofSeconds(3);
    private static final Duration LONGER_THAN_ANYBODY_WAITS = Duration.ofSeconds(10);
    private static final Pattern LATE = Pattern.compile("card_late_(\\d{1,5})");

    private final ConcurrentMap<UUID, Payment> payments = new ConcurrentHashMap<>();
    private final Callbacks callbacks;

    PaymentProvider(Callbacks callbacks) {
        this.callbacks = callbacks;
    }

    /** The same ID is the same payment, however often it is sent. */
    @PostMapping("/payments")
    Payment pay(@Valid @RequestBody Pay request) throws InterruptedException {
        Payment payment = payments.compute(request.id(), (id, known) -> {
            // Also if it was cancelled before it came.
            Payment before = known == null
                    ? new Payment(id, Status.PENDING, request.amountMinor(), request.currency(), request.method(), 0)
                    : known;
            return new Payment(
                    id,
                    before.status(),
                    before.amountMinor(),
                    before.currency(),
                    before.method(),
                    before.requests() + 1);
        });
        if (payment.status() != Status.PENDING) {
            return payment;
        }
        String method = request.method();
        boolean isFirst = payment.requests() == 1;
        Matcher late = LATE.matcher(method);
        if (late.matches()) {
            if (isFirst) {
                callbacks.after(
                        Duration.ofSeconds(Long.parseLong(late.group(1))), () -> end(request.id(), Status.SUCCEEDED));
            }
            return payment;
        }
        return switch (method) {
            case "card_ok" -> end(request.id(), Status.SUCCEEDED);
            case "card_slow" -> {
                if (isFirst) {
                    callbacks.after(SLOW, () -> end(request.id(), Status.SUCCEEDED));
                }
                yield payment;
            }
            case "card_timeout" -> {
                Payment paid = end(request.id(), Status.SUCCEEDED);
                Thread.sleep(LONGER_THAN_ANYBODY_WAITS);
                yield paid;
            }
            case "card_broken" -> {
                if (payment.requests() <= 2) {
                    throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
                }
                yield end(request.id(), Status.SUCCEEDED);
            }
            default -> end(request.id(), Status.DECLINED);
        };
    }

    /** Works for a payment that has not arrived yet, too: it will be refused then. */
    @PostMapping("/payments/{id}/cancel")
    Payment cancel(@PathVariable UUID id) {
        Payment payment = payments.computeIfAbsent(id, unknown -> new Payment(id, Status.PENDING, 0, null, null, 0));
        boolean isUnstoppable =
                payment.method() != null && LATE.matcher(payment.method()).matches();
        return isUnstoppable ? payment : end(id, Status.CANCELLED);
    }

    @PostMapping("/payments/{id}/refund")
    Payment refund(@PathVariable UUID id) {
        Payment refunded = payments.computeIfPresent(
                id, (key, known) -> known.status() == Status.SUCCEEDED ? known.with(Status.REFUNDED) : known);
        if (refunded == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return refunded;
    }

    /** To compare the money with the tickets. */
    @GetMapping("/payments")
    List<Payment> all() {
        return List.copyOf(payments.values());
    }

    /** Only a payment that is still open can end. */
    private Payment end(UUID id, Status status) {
        boolean[] isNew = new boolean[1];
        Payment ended = payments.compute(id, (key, known) -> {
            if (known == null) {
                throw new IllegalStateException("Unknown payment");
            }
            isNew[0] = known.status() == Status.PENDING;
            return isNew[0] ? known.with(status) : known;
        });
        if (isNew[0]) {
            callbacks.send(id, status);
            callbacks.send(id, status);
        }
        return ended;
    }
}
