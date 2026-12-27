package dev.holdrow.holds;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.SortedSet;
import java.util.UUID;

/** How the seats of a new hold are taken when others want the same ones at the same moment (docs/adr/0002). */
interface HoldStrategy {

    /**
     * What a hold needs.
     *
     * @param seats all of them or none, in the order in which everybody takes them
     */
    record Claim(UUID event, UUID hold, SortedSet<String> seats, Instant until) {}

    /** Before the transaction begins, so that many can be refused without one. */
    Attempt begin(String customer, UUID event, SortedSet<String> seats);

    /** Seats that were held or sold are free again. The change is committed. */
    default void givenBack(UUID event, Collection<String> seats) {}

    /** One customer who wants seats. After {@link #take} either {@link #succeeded} or {@link #failed} is called. */
    interface Attempt {

        /** Seats that somebody else has as far as one can see now. If there are any, nothing more is tried. */
        default SortedSet<String> taken() {
            return Collections.emptySortedSet();
        }

        /**
         * Takes the seats as a part of the running transaction. Only this decides.
         *
         * @return the seats that somebody else has, or an empty set if all were taken. If it is not empty the caller
         *     must roll back.
         */
        SortedSet<String> take(Claim claim);

        /** The transaction is committed and the seats are held for this time. */
        default void succeeded(Duration left) {}

        /** No seats were taken, or nobody knows. */
        default void failed() {}
    }
}
