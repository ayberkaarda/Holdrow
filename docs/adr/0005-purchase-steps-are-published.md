# ADR-0005: The steps of a purchase are also the outbox

Status: accepted

## Context

Others want to know what becomes of purchases, for example a service that sends tickets by mail. They should neither slow down the sale nor miss anything. Writing to the database and to Kafka separately loses or invents events when the service dies in between.

## Decision

- **What is published is `purchase_step`.** A trigger writes each step in the transaction that changes the purchase, so a step exists exactly when it happened. A usual outbox would be a second table with the same rows.
- **One instance at a time publishes.** It holds an advisory lock, sends the oldest unpublished steps to the topic `holdrow.purchases`, waits until Kafka has confirmed all of them, and marks them. The others try again half a second later.
- **At least once, in order for each purchase.** The key is the ID of the purchase, so all of its steps are in one partition. If anything fails, all of the batch is sent again. Each event has its position in the purchase: whoever has seen that position or a later one ignores it.
- **Events contain what a reader needs**: state, reason, seats, amount, and the ID of the customer as the identity provider knows it. No name, address or payment method.
- **The saga itself does not use Kafka** ([ADR-0004](0004-checkout-is-a-stored-saga.md)). While Kafka is away people can still buy, and the news waits in the table.

## Alternatives

- **Change data capture** with Debezium reads the log of the database. It has less delay, but it is one more system, and readers would see our tables instead of events.
- **Sending after the commit** without a table loses events when the service dies.

## Consequences

- One database connection is busy while a batch is sent, for a few seconds at most if Kafka does not answer.
- Published steps stay in the table, because they are also the history of the purchase.
- Whoever has access to the topic sees who bought which seats.
