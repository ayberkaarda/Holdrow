# ADR-0002: Hold strategies behind one interface, row locks first

Status: accepted. Phase 3 adds the other two strategies and measures all of them.

## Context

When a sale opens, hundreds of requests want the same rows. They can wait for each other, fail and try again, or be sorted out before they reach the database. Which one is best depends on how many people want the same seats, so it should be measured and not guessed.

## Decision

- **A strategy does one thing: take the seats of a hold, all or none**, inside a transaction that has already added the hold. Everything else is the same for all of them: limits, the sale window, the history, the end of a hold.
- **The first strategy locks the rows.** Whoever comes second waits, then sees what became of the seats. That gives an exact answer: the seats that are named as taken are taken.
- **Everybody locks in the order of the seat names.** With one order for all there is no circle of customers who wait for each other.
- **The lock is `for no key update`.** The history of a hold refers to the rows of its seats, and the check of that reference shares a lock on their keys. A plain `for update` waits for it. Two customers who want the same seat then both share the lock and both wait for the other to let go. The race test found this: 71 deadlocks in one run.
- **An ended hold is free at once.** Its rows are tidied up every second, but nobody waits for that: every query compares the end with the clock of the database.

- **The end of a hold and of the sale are decided when a request begins.** If it then waits for a lock, a hold can be up to five seconds shorter, and one can be made that long after the sale has closed.
- **All seats of a request are locked, also those that somebody has.** With "is it free" as a condition of the same query, PostgreSQL would look before it locks. A seat that is given back while the request waits for another one would be reported as taken.

## Alternatives

- **`skip locked`** never waits. But a seat whose hold is just being rolled back would be reported as taken, and the customer picks another one for no reason.
- **`nowait`** has the same problem and aborts the transaction.
- **Advisory locks** protect only against code that also uses them.

## Consequences

- While a request waits it keeps a database connection. The pool, a lock timeout of five seconds and later the waiting room limit how many do.
- A request never opens a second connection while it has one. With all connections taken by requests that need another, everything would stand still. The race test found this one too.
