# ADR-0006: Limits for requests and for tickets

Status: accepted

## Context

Few customers with programs can send more requests than everybody else together, and can buy what others wanted. The service runs in several instances, so a limit that each one keeps for itself grows with their number.

## Decision

- **Requests are limited by address and by customer.** The address is checked before the access token, so tokens that are made up are limited too. The customer is checked after it, so many addresses do not help one customer.
- **The limit is a pace and a number at once** (generic cell rate algorithm). One time is stored for each client. Unlike with a counter for each minute, nobody gets twice the limit at the change of the minute.
- **Redis counts for all instances.** Without Redis each instance counts for itself. That is less strict, and better than refusing everybody or nobody. When Redis goes or comes back, a client begins anew once.
- **IPv6 addresses are limited by network** of 64 bits, because one customer has a whole one.
- **Who is refused gets `429`** with code `rate_limited` and the time to wait in `Retry-After`.
- **The payment provider has no limit.** Its callbacks come from few addresses for all customers, and their signature is checked. A callback with an access token is not from the provider and is counted.
- **The number of tickets for each customer and event counts what was bought before.** It is checked in the transaction that adds the hold. Each customer has at most one hold for an event, enforced by an index, so nobody can pass the check twice at the same time. Tickets that were given back do not count.

## Consequences

- Many people behind one address share its limit. It is 50 requests in a second by default, and can be changed.
- Behind a proxy, `HOLDROW_FORWARD_HEADERS=native` is needed. Otherwise all customers have the address of the proxy.
- A person with several accounts has several limits. Only the identity provider can do something about that.
