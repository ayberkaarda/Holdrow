package dev.holdrow.holds;

import dev.holdrow.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import org.springframework.http.HttpStatus;

/** Somebody else has some of the seats, so none were held. */
class SeatsTaken extends ApiException {

    private static final long serialVersionUID = 1L;

    SeatsTaken(SortedSet<String> seats) {
        super(
                HttpStatus.CONFLICT,
                "seats_taken",
                "No seats were held. Somebody else has " + String.join(", ", seats) + ".",
                Map.of("seats", List.copyOf(seats)));
    }
}
