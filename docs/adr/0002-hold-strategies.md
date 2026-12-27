# ADR-0002: Three hold strategies behind one interface, optimistic by default

Status: accepted. The numbers are in [strategies.md](../strategies.md).

## Context

When a sale opens, hundreds of requests want the same rows. They can wait for each other, try their luck, or be sorted out before they reach the database. Which one is best depends on how many people want the same seats, so it should be measured and not guessed.

## Decision

- **A strategy does one thing: take the seats of a hold, all or none**, inside a transaction that has already added the hold. It may also refuse before the transaction begins. Everything else is the same for all of them: limits, the sale window, the history, the end of a hold.
- **`pessimistic` locks the rows, then looks.** Whoever comes second waits, then sees what became of the seats.
- **`optimistic` looks without a lock and refuses at once if somebody has a seat.** Otherwise it takes each seat on the condition that it is still free. The state of the seat stands in for a version number: a seat that was held and given back in the meantime has another version, but is free all the same.
- **`redis` puts a script in front of `optimistic`** that claims all seats or none. Only PostgreSQL gives seats away.
- **Redis is never believed for longer than three seconds.** All claims end by then, whatever becomes of the hold, and the next customer looks into the database again. If Redis is away, slow or empty, more requests reach the database. If it did not hear that a seat is free again, because it was away, the service died or another instance uses another strategy, the seat is refused for three seconds at most. An earlier version kept the claim for as long as the hold. One lost message then blocked a free seat for minutes.
- **Nobody waits in line for Redis.** One request at a time tries to make the first connection, and after some failures or slow answers nobody asks for a second.
- **`optimistic` is the default.** In a rush it is much faster than `pessimistic` and close to `redis`, and it needs nothing else.
- **Everybody locks in the order of the seat names.** With one order for all there is no circle of customers who wait for each other.
- **The lock is `for no key update`.** The history of a hold refers to the rows of its seats, and the check of that reference shares a lock on their keys. A plain `for update` waits for it. Two customers who want the same seat then both share the lock and both wait for the other to let go. The race test found this: 71 deadlocks in one run.
- **An ended hold is free at once.** Its rows are tidied up every second, but nobody waits for that: every query compares the end with the clock of the database.
- **The end of a hold and of the sale are decided when a request begins.** If it then waits for a lock, a hold can be up to five seconds shorter, and one can be made that long after the sale has closed.
- **`pessimistic` locks all seats of a request, also those that somebody has.** With "is it free" as a condition of the same query, PostgreSQL would look before it locks. A seat that is given back while the request waits for another one would be reported as taken.

## Alternatives

- **`skip locked`** never waits. But a seat whose hold is just being rolled back would be reported as taken, and the customer picks another one for no reason.
- **`nowait`** has the same problem and aborts the transaction.
- **Advisory locks** protect only against code that also uses them.

## Consequences

- While a request waits it keeps a database connection. The pool, a lock timeout of five seconds and later the waiting room limit how many do.
- With `optimistic` a seat that is given back a moment after the first look is reported as taken. With `redis` that can last three seconds.
- A request never opens a second connection while it has one. With all connections taken by requests that need another, everything would stand still. The race test found this one too.
