package dev.holdrow.holds;

import jakarta.validation.Valid;
import java.net.URI;
import java.security.Principal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HoldController {

    private final HoldService holds;

    HoldController(HoldService holds) {
        this.holds = holds;
    }

    /**
     * 201 for a new hold, 200 if the customer has held exactly these seats already. If the event has a waiting room, the
     * header has the pass.
     */
    @PostMapping("/v1/events/{event}/holds")
    ResponseEntity<Hold> hold(
            Principal customer,
            @PathVariable UUID event,
            @RequestHeader(name = "Holdrow-Pass", required = false) @Nullable String pass,
            @Valid @RequestBody HoldRequest request) {
        HoldService.Result result = holds.hold(customer.getName(), event, request.seats(), pass);
        return result.isNew()
                ? ResponseEntity.created(URI.create("/v1/holds/" + result.hold().id()))
                        .body(result.hold())
                : ResponseEntity.ok(result.hold());
    }

    /** What the customer holds for the event now. */
    @GetMapping("/v1/events/{event}/holds/mine")
    Hold mine(Principal customer, @PathVariable UUID event) {
        return holds.active(customer.getName(), event);
    }

    @GetMapping("/v1/holds/{hold}")
    Hold find(Principal customer, @PathVariable UUID hold) {
        return holds.find(customer.getName(), hold);
    }

    @DeleteMapping("/v1/holds/{hold}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(Principal customer, @PathVariable UUID hold) {
        holds.release(customer.getName(), hold);
    }
}
