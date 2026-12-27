# Architecture

Holdrow sells seats for events where thousands of people want the same ones within seconds. This document says how it is built. The reasons for each decision are in [adr](adr).

## What it promises

1. **No seat is sold twice.** Each seat of an event is one row, and the row names at most one hold.
2. **All or nothing.** A customer gets all of the seats that they asked for together, or none.
3. **A hold ends at its time**, whether or not anything has tidied up by then.
4. **Nobody pays without getting seats or the money back.** This holds when the service dies at any point, as long as it is started again and the provider answers some day and keeps to its answer.

## Parts

```mermaid
flowchart LR
    customer([Customer]) --> web[web: the shop]
    web --> server
    web -. demo sign-in .-> sandbox
    organizer([Organizer]) --> server
    subgraph holdrow [Holdrow]
        server[server: catalog, holds, purchases, payments, limits, waiting rooms, security]
        domain[domain: rules without a framework]
        server --> domain
    end
    server --> postgres[(PostgreSQL)]
    server -. rate limits, claims .-> redis[(Redis)]
    server -- steps of purchases --> kafka[(Kafka)]
    server -. public keys .-> sandbox[sandbox: stands in for an identity and a payment provider]
    server -- pay, cancel, refund --> sandbox
    sandbox -- signed callbacks --> server
```

| Module | What it is |
| --- | --- |
| `domain` | Sale windows, seat selections, and what follows from an answer of the payment provider. Compiles against the JDK alone |
| `server` | The service. Its packages have no cycles, which a test checks |
| `web` | The shop, a Next.js server. Keeps the access token away from the browser ([ADR-0008](adr/0008-the-shop-has-its-own-server.md)) |
| `sandbox` | A process of its own, because it plays companies that are not part of Holdrow. Never needed in production |

`server` is one deployable program. Nothing so far needs to scale or fail apart from the rest.

## Data

```mermaid
erDiagram
    venue ||--|{ seat : has
    venue ||--o{ event : hosts
    event ||--|{ price_category : has
    event ||--|{ event_seat : sells
    event ||--o| waiting_room : "may have"
    waiting_room ||--o{ waiting : "has a line of"
    seat ||--o{ event_seat : "is sold as"
    price_category ||--o{ event_seat : prices
    seat_hold ||--|{ seat_hold_seat : "was about"
    seat_hold |o--o{ event_seat : keeps
    seat_hold ||--o{ purchase : "is paid by"
    purchase ||--|{ purchase_step : "went through"
    purchase ||--o{ ticket : gives
    event_seat |o--o{ ticket : "is on"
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
        text state "ACTIVE, PAYING, COMPLETED, RELEASED or EXPIRED"
        timestamptz expires_at
    }
    purchase {
        uuid id PK "also the ID of the payment"
        text state "what has to be done next"
        timestamptz next_attempt_at "also the end of the lease"
    }
    ticket {
        uuid id PK
        text state "VALID or VOID, one valid for each seat"
    }
```

The service connects with a role that can neither delete anything nor change prices, halls or the end of a hold. A trigger refuses to take a seat from a hold that has not ended. Another role owns the schema and is only used by the container that migrates it.

## Waiting

An event can have a waiting room. Then holding seats needs a pass.

```mermaid
sequenceDiagram
    participant C as Customer
    participant S as Service
    participant P as PostgreSQL
    C->>S: POST /v1/events/{id}/line
    S->>P: a place at the end
    S-->>C: WAITING, position 212, about 5 minutes
    loop every second
        S->>P: lock the room, let in as many as the pace allows
    end
    C->>S: GET /v1/events/{id}/line/mine
    S-->>C: ADMITTED with a signed pass for five minutes
    C->>S: POST /v1/events/{id}/holds with Holdrow-Pass
```

The reasons are in [ADR-0007](adr/0007-waiting-room.md).

## Holding seats

```mermaid
sequenceDiagram
    participant C as Customer
    participant S as Service
    participant P as PostgreSQL
    C->>S: POST /v1/events/{id}/holds [G12, G13]
    S->>P: does somebody have one of them?
    opt yes
        S-->>C: 409 seats_taken with the names of those seats
    end
    S->>P: add an active hold for the customer
    Note over P: a unique index allows one per customer and event
    S->>P: give G12 and G13 to the hold, in this order and only if they are still free
    alt both were free
        S->>P: commit
        S-->>C: 201 with the end of the hold
    else somebody was faster
        S->>P: roll back
        S-->>C: 409 seats_taken with the names of those seats
    end
```

This is the default. Two other strategies are built in and [compared](strategies.md).

## Paying

```mermaid
sequenceDiagram
    participant C as Customer
    participant S as Service
    participant P as PostgreSQL
    participant M as Payment provider
    C->>S: POST /v1/holds/{id}/purchase
    S->>P: purchase PAYING, hold PAYING
    S-->>C: 202
    S->>M: take the money (ID of the purchase)
    alt an answer or a callback comes
        M-->>S: SUCCEEDED
        S->>P: lock purchase, hold and seats, sell them, add tickets, CONFIRMED
    else nobody knows
        S->>P: try again later
        Note over S,M: the same ID is the same payment
    end
    C->>S: GET /v1/purchases/{id}
    S-->>C: CONFIRMED with tickets
```

All states and the reasons are in [ADR-0004](adr/0004-checkout-is-a-stored-saga.md).

## What can go wrong

| Failure | What happens | Shown by |
| --- | --- | --- |
| Many customers want one seat | One gets it, all others get `seats_taken` | `HoldRaceTest` |
| Overlapping seats in any order | Everybody locks in the same order, so nobody waits in a circle | `HoldRaceTest` |
| A client sends its request twice | The second one returns the same hold | `HoldTest`, `HoldRaceTest` |
| A customer opens two tabs to get more seats | One hold per customer and event, enforced by an index | `HoldRaceTest` |
| A client sends too many requests | `429`, counted over all instances, or by each one if Redis is away | `RateLimitTest`, `RateLimitTest` of the domain |
| Several instances let people in at once | Together they keep the pace | `WaitingRoomTest`, `AdmissionTest` |
| Somebody makes up a pass, or uses that of another person | `403` | `WaitingRoomTest` |
| A customer buys several times to get more tickets | `409` with code `purchase_limit` | `CheckoutTest` |
| Redis stops, forgets everything or was never there | The database decides alone about seats, each instance counts requests for itself, and nobody waits long | `RedisFailureTest`, `RedisNeverThereTest`, `RateLimitTest` |
| Tidying up is late or stands still | A hold that is over counts as free for the next customer | `HoldTest` |
| A mistake in the service tries to give a seat away twice | The database refuses | `HoldTest` |
| Thousands of people look at the hall at once | They share readings of the database, and no answer is older than its question | `SharedReadsTest` |
| The provider fails before or after it took the money | The same payment is sent again until there is an answer | `CheckoutTest` |
| A callback comes twice, late, in the wrong order or from somebody else | It changes nothing | `CheckoutTest`, `PurchaseStateTest` |
| The hold ends while the money is on its way | The seats are sold if all are still free, otherwise the money goes back | `CheckoutTest` |
| The service dies before or after a request to the provider | Another worker goes on when the lease ends | `CheckoutFailureTest` ends the worker thread, `load/failures.sh` kills the process |
| All of this at once | Every payment has a ticket or was given back | `CheckoutFailureTest` and `load/failures.sh` compare the tickets with what the provider knows |
| Kafka does not answer | People still buy and still get in from the line. The events wait in the database and are sent later, in order | `PurchaseEventsTest`, `JobsTest` |
| Too many requests for the database | `503` with code `busy` after a few seconds, nothing was changed | [5,000 customers for 500 seats](benchmarks.md) |
| The identity provider does not answer | Known keys are used for another hour. Without them `503` with code `unavailable` | `SecurityTest` checks that made-up keys do not flood the provider |

## Phases

1. Catalog, seat inventory and one hold strategy.
2. Checkout saga and fake payment provider.
3. The other two hold strategies and a comparison harness.
4. Waiting room, rate limiting and purchase limits.
5. Observability, failure tests and load test report.
6. Shop.
