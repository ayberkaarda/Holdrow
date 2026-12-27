package dev.holdrow.catalog;

import java.util.List;

/** Where the seats of an event are. Never changes, so clients may keep it. */
public record SeatMap(List<Seat> seats) {

    /** What the name of a seat looks like, for example G12. */
    public static final String SEAT = "[A-Za-z0-9-]{1,20}";

    public record Seat(
            String id, String section, String row, int number, String category, double x, double y, double angle) {}
}
