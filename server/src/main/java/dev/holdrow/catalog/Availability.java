package dev.holdrow.catalog;

import java.time.Instant;
import java.util.List;

/**
 * Which seats cannot be had at a moment. All others are available, but that may have changed when the answer arrives:
 * only a hold is a promise.
 */
public record Availability(Instant asOf, List<String> held, List<String> sold) {}
