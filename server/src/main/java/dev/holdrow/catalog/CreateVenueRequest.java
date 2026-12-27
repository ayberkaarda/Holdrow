package dev.holdrow.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** A hall with all of its seats. */
record CreateVenueRequest(
        @NotBlank @Size(max = 200) String name,
        @NotBlank @Size(max = 200) String city,
        @NotEmpty @Size(max = 20_000) List<@NotNull @Valid NewSeat> seats) {

    /**
     * @param x from the middle of the stage to the right, as the audience sees it
     * @param y from the edge of the stage towards the back
     * @param angle in radians, 0 if the seat faces the stage straight on
     */
    record NewSeat(
            @NotNull @Pattern(regexp = SeatMap.SEAT) String id,
            @NotBlank @Size(max = 50) String section,
            @NotBlank @Size(max = 10) String row,
            @Min(1) int number,
            @Min(-100_000) @Max(100_000) double x,
            @Min(-100_000) @Max(100_000) double y,
            @Min(-7) @Max(7) double angle) {}
}
