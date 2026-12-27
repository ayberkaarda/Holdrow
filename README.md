<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Holdrow" width="340">
</picture>

**Ticket booking for sales where thousands of people want the same seats within seconds. No seat is sold twice, and nobody pays without getting tickets or the money back.**

English | [Türkçe](README.tr.md)

[![CI](https://github.com/ayberkaarda/Holdrow/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Holdrow/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/held.png" alt="The Holdrow shop: a hall with 500 seats, three of them held together for the customer, and a countdown until they have to be paid" width="900">

</div>

> **Pre-release.** All six phases are done and covered by integration, failure, load and browser tests. There is no tagged release yet. See [Project status](#project-status).

**The problem.** A sale opens, and thousands of people press the same button for the same seats. Two of them must never get one seat. Three friends want three seats or none. The payment provider takes the money and then does not answer, while the hold runs out and the service restarts. Holdrow is a backend that keeps its promises through all of this, with a shop to try it.

**Worth a look:**

- **It is killed while people buy.** For every pull request a test ends the service six times with `SIGKILL` and stops Redis, Kafka and PostgreSQL, then compares the money with the tickets and the hall, seat by seat ([report](docs/benchmarks.md#killing-the-service-while-people-buy)).
- **5,000 customers, 500 seats.** All 500 were sold in every run and none twice. The report also says where one small machine is too slow, and what a waiting room changes ([report](docs/benchmarks.md)).
- **Three ways to hold seats, measured.** Row locks, conditional updates and Redis behind one interface. The numbers decided the default, and Redis lost to simplicity ([comparison](docs/strategies.md)).
- **A payment without an answer is not a failed payment.** Each step is stored before it is taken and repeated until the provider says what happened. If the seats are gone by then, the money goes back ([ADR-0004](docs/adr/0004-checkout-is-a-stored-saga.md)).
- **Redis may forget everything at any time.** It makes refusals faster and counts requests, but only PostgreSQL gives seats away ([ADR-0002](docs/adr/0002-hold-strategies.md)).
- **A waiting room that is fair.** One place for each customer, let in at a pace the organizer chooses. The pass works only in the account that waited ([ADR-0007](docs/adr/0007-waiting-room.md)).
- **The browser never sees the access token.** The shop has a server of its own that passes on a fixed list of requests ([ADR-0008](docs/adr/0008-the-shop-has-its-own-server.md)).

## Demo

<img src="docs/images/demo.webp" alt="Recording of the shop: four seats are chosen, somebody else takes one and none is held, the other three are held, paid with a slow card, and the tickets arrive" width="900">

The recording shows the real shop against a running stack. While Ada chooses four seats, somebody else takes one of them. Holdrow holds none and says which seat is gone. Ada holds the other three and pays with a card that takes three seconds.

## Features

- **Halls with numbered seats**, drawn from the coordinates that the organizer sent, with a price for each area.
- **Holds** of several seats, all or none, that end on time whether or not anything has tidied up.
- **Checkout** with a payment provider that can be slow, silent or broken. Signed callbacks that may come twice, late or in the wrong order.
- **Cancelling** until the doors open, with the money back.
- **Waiting room** for each event: place, estimated time, and a pass that is good for five minutes.
- **Limits**: tickets for each customer and event, requests for each address and customer.
- **Events in Kafka** for every step of a purchase, sent from the database, so none is lost.
- **Shop** for a mouse, a finger or a keyboard. After a reload it asks what is true now.
- **Metrics, traces and a dashboard** that say who is waiting for a ticket or for money.

Non-goals: real payments, printing or scanning tickets, reselling, and seats without numbers.

## Architecture

```mermaid
flowchart LR
  B["Browser"]
  WEB["Shop<br/>Next.js, keeps the token"]
  subgraph Service["Holdrow (Spring Boot, any number of instances)"]
    API["HTTP API<br/>limits, waiting room"]
    HOLD["Holds<br/>three strategies"]
    SAGA["Checkout<br/>stored steps, workers with a lease"]
  end
  PG[("PostgreSQL<br/>seats, holds, purchases,<br/>line, steps")]
  R[("Redis<br/>claims, counters")]
  K[("Kafka<br/>steps of purchases")]
  P["Sandbox<br/>identity and payment provider"]
  OBS["Prometheus / Tempo / Grafana"]

  B --> WEB --> API
  API --> HOLD --> PG
  API --> SAGA --> PG
  API -. "may be away" .-> R
  SAGA -- "pay, cancel, refund" --> P
  P -- "signed callbacks" --> API
  PG -- "in order" --> K
  Service -.-> OBS
```

**Critical path: the provider took the money, and nobody heard the answer**

```mermaid
sequenceDiagram
  participant C as Customer
  participant S1 as Instance 1
  participant DB as PostgreSQL
  participant M as Payment provider
  participant S2 as Instance 2
  C->>S1: pay for the held seats
  S1->>DB: purchase PAYING, seats stay held
  S1-->>C: 202, under way
  S1->>M: take 216 euros for purchase 7f3
  Note over S1: is killed before the answer
  Note over DB: the lease of instance 1 ends
  S2->>DB: which purchases need a step?
  S2->>M: take 216 euros for purchase 7f3
  M-->>S2: done already, once
  alt the seats are still the customer's, or free
    S2->>DB: seats sold, tickets, CONFIRMED
  else somebody else has one
    S2->>DB: REFUNDING
    S2->>M: give the money back
  end
```

The data model, the other sequences and what can go wrong are in [docs/architecture.md](docs/architecture.md), the reasons are in [docs/adr/](docs/adr/).

## Guarantees

| Promise | Holds because |
|---|---|
| No seat is sold twice | Each seat of an event is one row that names at most one hold. A trigger refuses to take it from a hold that has not ended ([ADR-0001](docs/adr/0001-one-row-for-each-seat.md)) |
| All seats or none | They change hands in one transaction, whichever strategy is used ([ADR-0002](docs/adr/0002-hold-strategies.md)) |
| A hold ends at its time | Every query compares the end with the clock of the database. Tidying up only makes it visible |
| Nobody pays without tickets or the money back | Steps are stored first and repeated with the same payment ID until the provider answers ([ADR-0004](docs/adr/0004-checkout-is-a-stored-saga.md)) |
| Every step of a purchase reaches Kafka, in order | It is written in the same transaction and sent from there. It can arrive twice ([ADR-0005](docs/adr/0005-purchase-steps-are-published.md)) |
| Without Redis or Kafka the sale goes on | Redis is only asked, never needed. What Kafka misses waits in the database |

They hold as long as the service is started again and the provider answers some day and keeps to its answer.

## Screenshots

Taken from the running stack with its sample data in a headless browser.

### Shows

![List of two shows on sale, one of them with a waiting room](docs/images/shows.png)

### Choosing seats

![The hall before a seat is chosen, with free, held and sold seats](docs/images/seats.png)

![Three seats chosen in row G, not held yet](docs/images/chosen.png)

### Somebody was faster

None of the seats is held, and the one that is gone is named.

![No seats were held because someone else just took row G, seat 14](docs/images/refused.png)

### Giving seats back

![Confirm dialog before three seats are released](docs/images/release-dialog.png)

### Paying

No money moves. Each test card shows what can happen.

![Checkout with five test cards and the time that is left](docs/images/checkout.png)

A declined card keeps the seats.

![The card was declined, the seats are still held](docs/images/declined.png)

![The seats are yours: three tickets](docs/images/confirmed.png)

### Tickets

![My tickets with one purchase of three seats](docs/images/tickets.png)

![Confirm dialog before three tickets are cancelled](docs/images/cancel-dialog.png)

![The money came back after cancelling](docs/images/refunded.png)

### Waiting room

![Join the line: 40 people go in every minute](docs/images/join.png)

Each dot is a person, each column a minute.

![129th in line, about three minutes from now](docs/images/line.png)

![It is your turn: five minutes to hold seats](docs/images/turn.png)

### Sign in

![Sign-in page that asks for any name](docs/images/sign-in.png)

### Phone

The whole hall first, then closer to choose.

<p>
  <img src="docs/images/hall-phone.png" alt="The whole hall on a phone with four areas to choose from" width="270">
  <img src="docs/images/near-phone.png" alt="Closer: seats with numbers and a small map" width="270">
  <img src="docs/images/held-phone.png" alt="Two seats held on a phone" width="270">
</p>
<p>
  <img src="docs/images/line-phone.png" alt="The waiting room on a phone" width="270">
  <img src="docs/images/leave-dialog-phone.png" alt="Confirm before leaving the line" width="270">
</p>

## Modules

| Module | Contents |
|---|---|
| `domain` | Sale windows, seat selections, pace and limits, and what follows from an answer of the payment provider. It depends on the JDK only |
| `server` | The service: HTTP, SQL, strategies, checkout, waiting rooms. Tests check that its packages have no cycles |
| `sandbox` | Plays the companies that are not part of Holdrow: an identity and a payment provider. Never needed in production |
| `web` | The shop. Its API types are generated from [docs/openapi.json](docs/openapi.json), which a test keeps current |

## Tech stack

| Area | Choice |
|---|---|
| Language | Java 25, TypeScript |
| Service | Spring Boot 4.2, Spring Security, Resilience4j, explicit SQL with `JdbcClient` |
| Data | PostgreSQL 18, Flyway, Redis 8, Kafka 4 |
| Shop | Next.js 16, React 19, plain CSS |
| Observability | Micrometer, OpenTelemetry, Grafana |
| Tests | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright, k6 |

## Quick start

**Requirements:** Docker with Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Holdrow.git
cd Holdrow
docker compose up --build --wait
```

Open http://localhost:3000 and sign in with any name. "Tevren" goes straight to the seats, "Tevren, second night" has a waiting room. The API is on http://localhost:8080, its documentation on http://localhost:8080/docs.

The same with the API:

```sh
JSON="Content-Type: application/json"
token() { curl -s localhost:8070/tokens -H "$JSON" -d "{\"subject\":\"$1\"}" | sed 's/.*"accessToken":"\([^"]*\)".*/\1/'; }
ANNA="Authorization: Bearer $(token anna)"
BEN="Authorization: Bearer $(token ben)"
EVENT=$(curl -s localhost:8080/v1/events | sed 's/.*"items":\[{"id":"\([^"]*\)".*/\1/')

curl -s localhost:8080/v1/events/$EVENT/holds -H "$ANNA" -H "$JSON" -d '{"seats": ["G12", "G13"]}'
curl -s localhost:8080/v1/events/$EVENT/holds -H "$BEN" -H "$JSON" -d '{"seats": ["G13", "G14"]}'
```

Anna has both seats for eight minutes. Ben gets neither, and learns why (shortened):

```json
{"status": 409, "code": "seats_taken", "seats": ["G13"]}
```

Anna pays with `POST /v1/holds/{hold}/purchase` and `{"paymentMethod": "card_ok"}`. The answer is `202`, and `GET /v1/purchases/{purchase}` has the tickets a moment later. Other cards are declined, slow, late or broken, see [PaymentProvider](sandbox/src/main/java/dev/holdrow/sandbox/PaymentProvider.java).

`docker compose down -v` stops everything and deletes the data.

## Observability

```sh
HOLDROW_TELEMETRY=true docker compose --profile observability up --build --wait
```

Grafana on http://localhost:3001 has a dashboard named Holdrow: attempts to hold seats, purchases by state, the slowest unfinished purchase, refused and failed requests. Every step with the payment provider is a trace with the ID of the purchase.

<img src="docs/images/grafana.png" alt="Grafana dashboard under a light load: seats held per second, latency, purchases by state, purchases that need another step, time of a step with the payment provider" width="900">

Settings, metrics and what to do when something is wrong: [docs/operations.md](docs/operations.md).

## Benchmarks

5,000 customers want 500 seats. They arrive within ten seconds, choose seats, pay and wait for their tickets. The customers, the service and all databases shared one GitHub runner with four processors. Two runs each:

| | Without a waiting room | With one, 3,000 people a minute |
|---|---:|---:|
| Seats sold / valid tickets | 500 / 500 | 500 / 500 |
| Attempts to hold seats | 4,752 and 5,648 | 1,528 and 1,485 |
| Refused with `503 busy` | 262 and 142 | 152 and 3 |
| Holding seats, p95 | 2.7 s and 1.3 s | 5.6 s and 2.2 s |
| From looking at the hall to the tickets, p50 | 13.8 s and 9.5 s | 7.1 s and 4.5 s |

The times say how a small, overloaded machine behaves, not how fast the service can be. With the waiting room, they do not include the time in line. Method, more numbers, the comparison of the hold strategies and the failure test: [docs/benchmarks.md](docs/benchmarks.md) and [docs/strategies.md](docs/strategies.md).

## Running tests

```sh
./gradlew build                        # service: formatting, static analysis, all tests; needs JDK 25 and Docker
cd web && pnpm install
pnpm lint && pnpm test && pnpm build   # shop
SHOP=http://localhost:3000 API=http://localhost:8080 SANDBOX=http://localhost:8070 pnpm e2e   # shop on the running stack
```

`scripts/smoke.sh` checks a running stack from the outside, `load/failures.sh` kills it while people buy, and `load/rush.sh` sends 5,000 customers.

## CI

Every pull request has to pass these jobs:

| Job | Checks |
|---|---|
| `build` | Error Prone with warnings as errors, formatting, unit, property and integration tests against real PostgreSQL, Redis and Kafka |
| `web` | Types, lint, formatting, unit tests, production build |
| `stack` | The Compose stack from the outside: smoke test, events in Kafka, browser tests on desktop and phone with accessibility checks |
| `failures` | The service is killed and its neighbours are stopped while people buy, then money, tickets and seats are compared |
| `dependencies` | Known vulnerabilities in the locked dependencies of both builds |

The rush and the comparison of the strategies run when something they measure changes.

## Security notes

- The passwords and secrets in `docker-compose.yml` are examples. Do not use them anywhere else.
- The sandbox gives a token to everybody who asks, also to organizers. Never run it next to real data. The service accepts any issuer with a public key set ([ADR-0003](docs/adr/0003-identities-come-from-outside.md)).
- The service runs with a database role that can neither delete anything nor change prices, halls or the end of a hold. Migrations run in a process of their own with another role.
- Compose publishes the ports only on the loopback address. The service believes `X-Forwarded-For` from private networks, so do not make it reachable past the shop or a proxy that sets the header.

## Project status

| Phase | Scope | Status |
|---|---|---|
| 1 | Halls, events, seats and holds | Done |
| 2 | Checkout, payment provider, events | Done |
| 3 | Three hold strategies and their comparison | Done |
| 4 | Limits and waiting room | Done |
| 5 | Observability, failure tests, load tests | Done |
| 6 | Shop | Done |

### Known limitations

- The waiting room limits how many people come in every minute, not how many are inside.
- One person with several accounts has several places in line and several ticket limits.
- With the Redis strategy, a seat that was just given back can be refused for up to three seconds.
- While the provider does not answer, the purchase stays under way, for hours if need be. The seats are free again when the hold ends, but the customer cannot hold others for that show until the provider has answered.
- Nothing compares the provider's own list of payments with the purchases every day, and chargebacks are not handled.
- The API does not know the time zone of a hall. The shop has one setting for all of them.
- The shop was tested in Chromium only, and with simulated touch instead of a real phone.

## Project structure

```
domain/       rules without a framework
server/       the service, its migrations and tests
sandbox/      identity and payment provider for demos and tests
web/          the shop
deploy/       Grafana dashboard
load/         k6 scenarios and the failure test
scripts/      sample data and smoke test
docs/         architecture, operations, measurements, decisions
```

## Documentation

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Data model, holding, paying, waiting, what can go wrong |
| [docs/operations.md](docs/operations.md) | Ports, settings, metrics and what to do when something is wrong |
| [docs/benchmarks.md](docs/benchmarks.md) | The rush and the failure test: method, numbers and what limits them |
| [docs/strategies.md](docs/strategies.md) | The three hold strategies compared |
| [web/README.md](web/README.md) | Settings and commands of the shop |
| [docs/adr/](docs/adr/) | Decision records |

## Contributing

Issues and pull requests are welcome. Run the tests above first. A change of the API also needs a new `docs/openapi.json` and `pnpm api` in `web`; a test says when it is missing. Migrations that are on `main` are never edited.

## License

Released under the [MIT License](LICENSE).
