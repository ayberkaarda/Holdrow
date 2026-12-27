package dev.holdrow.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CatalogController {

    record EventList(List<Event> items) {}

    private final Catalog catalog;

    /** While a sale is running, everybody looks at the hall again and again. */
    private final SharedReads<UUID, Availability> availability;

    CatalogController(Catalog catalog) {
        this.catalog = catalog;
        this.availability = new SharedReads<>(catalog::availability);
    }

    @PostMapping("/v1/venues")
    @ResponseStatus(HttpStatus.CREATED)
    Venue addVenue(@Valid @RequestBody CreateVenueRequest request) {
        return catalog.add(request);
    }

    @PostMapping("/v1/events")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<Event> addEvent(@Valid @RequestBody CreateEventRequest request) {
        Event event = catalog.add(request);
        return ResponseEntity.created(URI.create("/v1/events/" + event.id())).body(event);
    }

    @GetMapping("/v1/events")
    EventList events(@RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return new EventList(catalog.upcoming(limit));
    }

    @GetMapping("/v1/events/{event}")
    Event event(@PathVariable UUID event) {
        return catalog.event(event);
    }

    @GetMapping("/v1/events/{event}/seats")
    ResponseEntity<SeatMap> seats(@PathVariable UUID event) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(catalog.seats(event));
    }

    @GetMapping("/v1/events/{event}/availability")
    Availability availability(@PathVariable UUID event) {
        return availability.get(event);
    }
}
