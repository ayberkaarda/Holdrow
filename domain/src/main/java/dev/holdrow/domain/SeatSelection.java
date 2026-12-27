package dev.holdrow.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Seats that one customer wants together: all of them or none.
 *
 * <p>They are sorted. Everybody takes seats in this order, so two customers who want the same ones cannot wait for each
 * other.
 */
public record SeatSelection(SortedSet<String> seats) {

    public SeatSelection {
        seats = Collections.unmodifiableSortedSet(new TreeSet<>(seats));
        if (seats.isEmpty()) {
            throw new IllegalArgumentException("Nothing is selected");
        }
    }

    public static SeatSelection of(Collection<String> seats) {
        return new SeatSelection(new TreeSet<>(seats));
    }

    public boolean isWithin(int seatsPerCustomer) {
        return seats.size() <= seatsPerCustomer;
    }
}
