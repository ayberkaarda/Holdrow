package dev.holdrow.line;

import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LineController {

    private final Line line;

    LineController(Line line) {
        this.line = line;
    }

    /** Joining again changes nothing for who is waiting or has a pass that is still good. */
    @PostMapping("/v1/events/{event}/line")
    Place join(Principal customer, @PathVariable UUID event) {
        return line.join(customer.getName(), event);
    }

    /** Ask again after {@code askAgainSeconds} while the state is WAITING. */
    @GetMapping("/v1/events/{event}/line/mine")
    Place mine(Principal customer, @PathVariable UUID event) {
        return line.find(customer.getName(), event);
    }

    @DeleteMapping("/v1/events/{event}/line/mine")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(Principal customer, @PathVariable UUID event) {
        line.leave(customer.getName(), event);
    }
}
