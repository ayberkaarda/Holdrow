# ADR-0004: Checkout is a saga in one table, and late money buys free seats

Status: accepted

## Context

Seats are in our database and money is at a payment provider. No transaction covers both. The provider can fail before or after it took the money, answer late, not answer, and report a result twice or in the wrong order. The service can die between any two steps. Still nobody may pay without getting tickets or the money back.

## Decision

- **A purchase is a row whose state says what still has to be done**, and it is stored before anything is done.

  ```mermaid
  stateDiagram-v2
      [*] --> PAYING
      PAYING --> CONFIRMED : paid, seats are there
      PAYING --> FAILED : refused
      PAYING --> CANCELLING : the hold is over, result unknown
      CANCELLING --> CONFIRMED : was paid after all, seats are still free
      CANCELLING --> FAILED : stopped
      PAYING --> REFUNDING : paid, seats are gone
      CANCELLING --> REFUNDING : paid, seats are gone
      FAILED --> REFUNDING : was paid although it was refused
      CONFIRMED --> REFUNDING : cancelled by the customer
      REFUNDING --> REFUNDED : the money is back
  ```

- **A worker goes on with whatever is due.** It takes a purchase with a lease of 30 seconds, talks to the provider without an open transaction, and stores what follows. If it dies, the purchase is due again when the lease ends, for any instance of the service. After a failure the next attempt waits twice as long, up to 30 seconds, half of it at random.
- **Every request to the provider can be repeated.** Our ID of the purchase is its ID of the payment, so paying, cancelling and refunding happen once however often they are sent. A failure or a timeout therefore never means "not paid". It means "ask again".
- **Answers and callbacks take the same way.** One transaction locks the purchase and looks at its state. News that is old, doubled or in the wrong order changes nothing. Callbacks have an HMAC signature with a time and only make things faster: without them the worker finds out by itself how an open payment ended.
- **A payment does not make a hold longer.** Otherwise anybody could keep seats with a payment that never ends. When the hold is over the seats are free for others, and the worker tells the provider to stop the payment.
- **Late money buys the seats if all of them are still free.** If somebody else has one of them, or the doors have opened by then, all of the money goes back. The customer never gets a part of the seats. The other way would be to always refund, but that disappoints somebody for the benefit of nobody.
- **The database guards the result.** Only the steps above are possible, there is one valid ticket for a seat, and each hold has one purchase that can give tickets. Every step stays in `purchase_step`.

## Alternatives

- **Steps as messages over Kafka.** Each step would need an outbox and a table of known messages, and the state would be spread over topics. All steps belong to one service, so a row and a query do the same with fewer parts.
- **A workflow engine** such as Temporal keeps the state for us, but is another system to run for six states.
- **Reserve the money first, take it after the seats are sold.** Good where the provider offers it, but a reservation can also be lost, late or doubled. The saga would have the same states and one more step.

## Consequences

- The provider has to accept our IDs, treat a repetition as the same payment, and remember a cancellation that comes before the payment. Many do the first two. The last one matters when a request is still on its way while the hold ends.
- A final answer of the provider has to be final. If it takes money after it has refused, its callback starts the refund. But the worker does not ask again about a payment that was refused, so without that callback nobody would notice. Comparing the provider's list of payments with ours every day would find it, and is not built.
- If the provider is away for hours, purchases stay unfinished for hours. They are never given up, because giving up would mean guessing about money. The customer cannot hold other seats for the event during that time.
- After a cancellation by the customer the seats are free at once, before the money is back.
- A chargeback, where the bank takes the money back after the sale, is not handled.
