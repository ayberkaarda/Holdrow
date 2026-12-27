package dev.holdrow.catalog;

import dev.holdrow.domain.SaleWindow;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Something that people buy seats for.
 *
 * @param saleState when this was read
 * @param admittedPerMinute how many people go in from the waiting room every minute, or null if there is no waiting room
 */
public record Event(
        UUID id,
        String name,
        Venue venue,
        Instant doorsAt,
        Instant startsAt,
        Instant saleOpensAt,
        Instant saleClosesAt,
        SaleWindow.State saleState,
        int seatsPerCustomer,
        int holdSeconds,
        String currency,
        @Nullable Integer admittedPerMinute,
        List<Category> categories) {

    /**
     * What a kind of seat costs.
     *
     * @param amountMinor the price of a seat in the smallest unit of the currency
     */
    public record Category(String name, long amountMinor) {}
}
