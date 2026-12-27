package dev.holdrow.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An event in a hall. Seats of sections without a price are not on sale.
 *
 * @param admittedPerMinute how many people go in from the waiting room every minute. Without it there is no waiting room
 */
record CreateEventRequest(
        @NotNull UUID venueId,
        @NotBlank @Size(max = 200) String name,
        @NotNull Instant doorsAt,
        @NotNull Instant startsAt,
        @NotNull Instant saleOpensAt,
        @NotNull Instant saleClosesAt,
        @Min(1) @Max(20) int seatsPerCustomer,
        @Min(30) @Max(3600) int holdSeconds,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @Nullable @Min(1) @Max(100_000) Integer admittedPerMinute,
        @NotEmpty @Size(max = 50) List<@NotNull @Valid NewCategory> categories) {

    /** @param amountMinor the price of a seat in the smallest unit of the currency */
    record NewCategory(
            @NotBlank @Size(max = 50) String name,
            @Min(0) @Max(100_000_000) long amountMinor,
            @NotEmpty @Size(max = 50) List<@NotBlank @Size(max = 50) String> sections) {}
}
