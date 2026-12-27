# ADR-0001: One row for each seat of an event

Status: accepted

## Context

The one thing that must never happen is that two people get the same seat. The rule has to hold when the service has a mistake, when several instances run, and when Redis is away.

## Decision

- **`event_seat` has exactly one row for each seat that is on sale.** Its key is the event and the seat. The row names the hold that has the seat, and there is only room for one.
- **Holds have a history of their own.** `seat_hold` and `seat_hold_seat` say who wanted what and how it ended. They are never read to decide whether a seat is free.
- **Check constraints tie the columns together**: a seat without a hold is available, a held seat has an end.
- **A trigger protects the owner.** It refuses to give a held seat to another hold before the first one has ended or was given back, and to change a sold seat. The service checks the same. This is for the day when it has a mistake.
- **The service cannot delete rows.** A row that is missing could be inserted a second time.

## Alternatives

- **A row for each sale, unique by event and seat.** Then there is nothing to lock for a seat that is free, and an ended hold has to be deleted before the next one fits in.
- **An exclusion constraint on time ranges** would describe holds well. But a hold that is given back early changes its range, and each new hold would be compared with the old ones.
- **A counter for each category** is much faster. It sells places, not seats.

## Consequences

- Creating an event writes one row for each seat, 500 for the sample hall.
- Popular seats are popular rows. How to deal with that is decided in [ADR-0002](0002-hold-strategies.md).
