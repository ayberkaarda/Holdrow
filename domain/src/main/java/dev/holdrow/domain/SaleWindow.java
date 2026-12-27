package dev.holdrow.domain;

import java.time.Instant;

/** When seats can be bought. The first moment belongs to it, the last does not. */
public record SaleWindow(Instant opensAt, Instant closesAt) {

    /** What a customer finds at a moment. */
    public enum State {
        NOT_YET_OPEN,
        OPEN,
        CLOSED
    }

    public SaleWindow {
        if (!opensAt.isBefore(closesAt)) {
            throw new IllegalArgumentException("A sale must open before it closes");
        }
    }

    public State at(Instant moment) {
        if (moment.isBefore(opensAt)) {
            return State.NOT_YET_OPEN;
        }
        return moment.isBefore(closesAt) ? State.OPEN : State.CLOSED;
    }
}
