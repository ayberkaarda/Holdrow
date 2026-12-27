package dev.holdrow.holds;

import java.time.Instant;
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

    /**
     * Takes the seats as a part of the running transaction.
     *
     * @return the seats that somebody else has, or an empty set if all were taken. If it is not empty the caller must
     *     roll back.
     */
    SortedSet<String> take(Claim claim);
}
