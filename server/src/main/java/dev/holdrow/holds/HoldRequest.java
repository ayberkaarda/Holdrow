package dev.holdrow.holds;

import dev.holdrow.catalog.SeatMap;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** All of these seats or none. */
record HoldRequest(@NotEmpty @Size(max = 20) List<@NotNull @Pattern(regexp = SeatMap.SEAT) String> seats) {}
