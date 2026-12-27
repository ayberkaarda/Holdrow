# Architecture

Holdrow sells seats for events where thousands of people want the same ones within seconds. This document says how it is built. The reasons for each decision are in [adr](adr).

## What it promises

1. **No seat is sold twice.** Each seat of an event is one row, and the row names at most one hold.
2. **All or nothing.** A customer gets all of the seats that they asked for together, or none.
3. **A hold ends at its time**, whether or not anything has tidied up by then.
4. **Nobody pays without getting seats or the money back.** Planned for phase 2.

## Parts

```mermaid
flowchart LR
    customer([Customer]) --> server
    organizer([Organizer]) --> server
    subgraph holdrow [Holdrow]
        server[server: catalog, holds, security]
        domain[domain: rules without a framework]
        server --> domain
    end
    server --> postgres[(PostgreSQL)]
    server -. public keys .-> sandbox[sandbox: stands in for an identity provider]
```

| Module | What it is |
| --- | --- |
| `domain` | Sale windows and seat selections. Compiles against the JDK alone |
| `server` | The service. Its packages have no cycles, which a test checks |
| `sandbox` | A process of its own, because it plays companies that are not part of Holdrow. Never needed in production |

`server` is one deployable program. Nothing so far needs to scale or fail apart from the rest.

## Data

```mermaid
erDiagram
    venue ||--|{ seat : has
    venue ||--o{ event : hosts
    event ||--|{ price_category : has
    event ||--|{ event_seat : sells
    seat ||--o{ event_seat : "is sold as"
    price_category ||--o{ event_seat : prices
    seat_hold ||--|{ seat_hold_seat : "was about"
    seat_hold |o--o{ event_seat : keeps
    event_seat {
        uuid event_id PK
        text seat_id PK
        text state "AVAILABLE, HELD or SOLD"
        uuid hold_id "at most one"
        timestamptz held_until
    }
    seat_hold {
        uuid id PK
        text customer
        text state "ACTIVE, RELEASED or EXPIRED"
        timestamptz expires_at
    }
```

The service connects with a role that can neither delete anything nor change prices, halls or the end of a hold. A trigger refuses to take a seat from a hold that has not ended. Another role owns the schema and is only used by the container that migrates it.

## Holding seats

```mermaid
sequenceDiagram
    participant C as Customer
    participant S as Service
    participant P as PostgreSQL
    C->>S: POST /v1/events/{id}/holds [G12, G13]
    S->>P: add an active hold for the customer
    Note over P: a unique index allows one per customer and event
    S->>P: lock G12 and G13 in this order, look which are free
    alt all are free
        S->>P: give them to the hold, commit
        S-->>C: 201 with the end of the hold
    else somebody has one
        S->>P: roll back
        S-->>C: 409 seats_taken with the names of those seats
    end
```

## What can go wrong

| Failure | What happens | Shown by |
| --- | --- | --- |
| Many customers want one seat | One gets it, all others get `seats_taken` | `HoldRaceTest` |
| Overlapping seats in any order | Everybody locks in the same order, so nobody waits in a circle | `HoldRaceTest` |
| A client sends its request twice | The second one returns the same hold | `HoldTest`, `HoldRaceTest` |
| A customer opens two tabs to get more seats | One hold per customer and event, enforced by an index | `HoldRaceTest` |
| Tidying up is late or stands still | A hold that is over counts as free for the next customer | `HoldTest` |
| A mistake in the service tries to give a seat away twice | The database refuses | `HoldTest` |
| Too many requests for the database | `503` with code `busy` after a few seconds, nothing was changed | not tested under load yet |
| The identity provider does not answer | Known keys are used for another hour. Without them `503` with code `unavailable` | `SecurityTest` checks that made-up keys do not flood the provider |

## Phases

1. Catalog, seat inventory and one hold strategy.
2. Checkout saga and fake payment provider.
3. The other two hold strategies and a comparison harness.
4. Waiting room, rate limiting and purchase limits.
5. Observability, failure tests and load test report.
6. Shop.
