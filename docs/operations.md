# Operations

## Processes and ports

| Port | Purpose | Published by Compose |
| --- | --- | --- |
| 8080 | HTTP API and its documentation under `/docs` | Yes, on the loopback address |
| 8081 | `/actuator/health`, `/actuator/prometheus` | No |
| 8070 | Sandbox that plays the identity and the payment provider. Gives a token to everybody, so never run it next to real data | Yes, on the loopback address |
| 3000 | Grafana, only with the `observability` profile | Yes, on the loopback address |

A separate run changes the database schema, with the credentials of the owner role. The service itself cannot do that.

## Settings

| Variable | Default | Meaning |
| --- | --- | --- |
| `HOLDROW_HOLD_STRATEGY` | `optimistic` | How seats are held: `pessimistic`, `optimistic` or `redis`, see the [comparison](strategies.md) |
| `HOLDROW_DB_POOL_SIZE` | 20 | Database connections |
| `HOLDROW_LIMIT_ADDRESS`, `..._AT_ONCE` | 50, 200 | Requests of one network address each second, and at once after a rest |
| `HOLDROW_LIMIT_CUSTOMER`, `..._AT_ONCE` | 5, 40 | The same for one customer |
| `HOLDROW_FORWARD_HEADERS` | `none` | Set it to `native` behind a proxy, or all customers have its address |
| `HOLDROW_CHECKOUT_PARALLEL` | 32 | Requests to the payment provider at the same time |
| `HOLDROW_PASS_SECRET` | | Signs the passes of waiting rooms. The same for all instances, at least 32 characters |
| `HOLDROW_PAYMENTS_SECRET` | | Checks the callbacks of the payment provider, at least 32 characters |
| `HOLDROW_TELEMETRY`, `HOLDROW_OTLP` | `false`, `http://localhost:4318` | Sends metrics and traces with OTLP, and where to |
| `HOLDROW_INSTANCE` | host name | Tells the metrics of several instances apart |
| `HOLDROW_TRACE_SAMPLING` | 1.0 | Share of requests that are traced. Lower it under load |

The shop has settings of its own, see [web/README.md](../web/README.md). It tells the service the address of each customer, so the service needs `HOLDROW_FORWARD_HEADERS=native` behind it.

## Seeing what happens

```sh
HOLDROW_TELEMETRY=true docker compose --profile observability up --build --wait
```

Grafana is on http://localhost:3001 with a dashboard named Holdrow. Every step with the payment provider is a trace with the ID of the purchase. Containers log JSON in the Elastic Common Schema.

| Metric | Meaning | Look into it when |
| --- | --- | --- |
| `holdrow.purchases.unfinished.age` | How long the slowest unfinished purchase has been in its state | It is more than a few minutes. Somebody waits for a ticket or for money. The log has the ID of a purchase after 12 attempts |
| `holdrow.purchases.unfinished` | Purchases that need another step | It does not go back after a rush |
| `holdrow.events.unpublished.age` | Age of the oldest step that Kafka has not taken | It grows. People still buy, but others do not hear of it |
| `holdrow.failures` | Refused and failed requests by the code that the client got | `busy`, `unavailable` or `internal_error` appear |
| `holdrow.holds` | Attempts to hold seats: `held` or `taken` | |
| `holdrow.purchases` | Purchases that came into a state | `REFUNDING` rises although nobody cancels: money comes later than holds last |
| `holdrow.checkout.step` | Time of a step with the payment provider | It rises: the provider is slow |
| `resilience4j.circuitbreaker.state` | Whether the payment provider is asked at all | `open` is 1 |
| `holdrow.without.redis` | Questions that Redis did not answer | It grows. Seats are still safe, but each instance counts requests for itself |
| `holdrow.line.waiting`, `holdrow.line.admitted` | People in line, and people who went in | Nobody goes in although people wait and the sale is open |
| `hikaricp.connections.pending` | Requests waiting for a database connection | It stays above zero |

The numbers about what is waiting come from the database, and all instances report the same ones. Use the maximum and not the sum.
