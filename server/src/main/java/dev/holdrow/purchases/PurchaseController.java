package dev.holdrow.purchases;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PurchaseController {

    /**
     * How to pay.
     *
     * @param paymentMethod what the payment provider gave the customer for a card. Never the number of the card
     */
    record PayRequest(
            @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,200}")
            String paymentMethod) {}

    record PurchaseList(List<Purchase> items) {}

    private final PurchaseService purchases;
    private final CheckoutWorker worker;

    PurchaseController(PurchaseService purchases, CheckoutWorker worker) {
        this.purchases = purchases;
        this.worker = worker;
    }

    /** 202 because the money takes its time. Look at the purchase until its state is final. */
    @PostMapping("/v1/holds/{hold}/purchase")
    ResponseEntity<Purchase> pay(Principal customer, @PathVariable UUID hold, @Valid @RequestBody PayRequest request) {
        PurchaseService.Started started = purchases.start(customer.getName(), hold, request.paymentMethod());
        Purchase purchase = started.purchase();
        if (started.isNew()) {
            worker.begin(purchase.id());
        }
        return ResponseEntity.status(started.isNew() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .location(URI.create("/v1/purchases/" + purchase.id()))
                .body(purchase);
    }

    @GetMapping("/v1/purchases/{purchase}")
    Purchase find(Principal customer, @PathVariable UUID purchase) {
        return purchases.find(customer.getName(), purchase);
    }

    /** The latest first. */
    @GetMapping("/v1/purchases")
    PurchaseList latest(Principal customer, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return new PurchaseList(purchases.latest(customer.getName(), limit));
    }

    /** The tickets stop being valid at once. The money follows. */
    @PostMapping("/v1/purchases/{purchase}/cancel")
    Purchase cancel(Principal customer, @PathVariable UUID purchase) {
        Purchase cancelled = purchases.cancel(customer.getName(), purchase);
        worker.begin(purchase);
        return cancelled;
    }
}
