# Measurements

The comparison of the three hold strategies is in [strategies.md](strategies.md). This page is about the whole purchase.

## 5,000 customers for 500 seats

5,000 customers arrive within ten seconds. Each one looks at the hall, chooses two free seats next to each other, needs half a second to one and a half to do so, takes others if somebody was faster, pays with a card that works at once, and asks until the tickets are there. Who finds no seat twice in a row leaves. With a waiting room they stand in line first, and 3,000 go in every minute.

Two runs on 27 December 2026. Times in milliseconds as p50 / p95 / p99, only of requests that got an answer other than `busy`.

| | Without a waiting room | | With one | |
| --- | ---: | ---: | ---: | ---: |
| | Run 1 | Run 2 | Run 1 | Run 2 |
| Seats sold | **500** | **500** | **500** | **500** |
| Valid tickets | **500** | **500** | **500** | **500** |
| Customers with tickets | 285 | 280 | 272 | 284 |
| Attempts to hold seats | 4,752 | 5,648 | 1,528 | 1,485 |
| Requests | 24,827 | 26,660 | 103,763 | 107,377 |
| Refused with `503 busy` | 262 | 142 | 152 | 3 |
| Looking at the hall | 1,870 / 13,635 / 15,175 | 979 / 9,507 / 10,954 | 12 / 876 / 1,685 | 3 / 367 / 825 |
| Holding seats | 744 / 2,681 / 3,710 | 265 / 1,305 / 1,745 | 750 / 5,582 / 6,940 | 478 / 2,227 / 2,973 |
| Being refused | 2,899 / 14,395 / 15,085 | 1,680 / 10,643 / 11,933 | 587 / 4,902 / 7,116 | 145 / 1,553 / 3,023 |
| From looking to tickets | 13,755 / 21,831 / 22,648 | 9,475 / 17,409 / 18,148 | 7,124 / 13,168 / 19,151 | 4,489 / 8,872 / 11,266 |
| Until everybody knew, max | 27,060 | 20,277 | 107,118 | 95,475 |

What this shows:

- **No seat was sold twice and none was left over**, in any run.
- **Without a waiting room, one small machine is too slow for this rush.** Some people waited more than ten seconds for an answer, and about 1 % of the requests in the worse run were refused because the database had no free connection. Nothing was lost: who tried again got an answer.
- **The waiting room makes buying calmer.** A third of the attempts were needed, and whoever was let in had their tickets in about half the time. The price is that the last people in line hear after more than a minute and a half that everything is sold.

What it does not show: how fast the service is on a machine of its own. The 5,000 customers, the service, PostgreSQL, Redis, Kafka and the payment provider shared four processors, and the times include waiting for a processor.

This test also found two mistakes, which are fixed. Every look at the hall was a query of its own, so on a busy desktop computer 13,606 requests found no database connection. Now people who look at the same time share one reading ([`SharedReads`](../server/src/main/java/dev/holdrow/catalog/SharedReads.java)). And when an instance counted requests without Redis, it could refuse people who had sent few.

## Killing the service while people buy

80 customers buy one to four seats with cards of every kind: some work, some are declined, some take the money and never answer, some pay after the hold is over. Half of the customers give their tickets back. Meanwhile the service is killed six times with `SIGKILL`, and then Redis, Kafka and PostgreSQL are stopped for eight seconds each. In the end the payments at the provider are compared with the tickets and with the hall, seat by seat.

One run with the Redis strategy on a desktop computer:

| What happened | |
| --- | --- |
| Purchases under way at the six kills | 26, 61, 57, 96, 76, 40, in the states `PAYING`, `CANCELLING` and `REFUNDING` |
| Began while Redis, Kafka, PostgreSQL was away | 203, 195, 24 |
| Confirmed, and paid | 1,098 |
| Declined, no money taken | 149 |
| Stopped in time, no money taken | 36 |
| Cancelled by the customer, refunded | 430 |
| Paid too late and the seats were gone, refunded | 29 |
| Money without tickets, tickets without money, wrong seats, unfinished purchases | **0** |

The test fails if a single ticket is made invalid by hand, and if too few purchases were hit. It runs for every pull request.

## Doing it again

```sh
load/rush.sh        # starts and removes its own stack; the customers alone need 3 GB of memory
docker compose up -d --build --wait server && docker compose run --rm seed
load/failures.sh    # HOLDROW_HOLD_STRATEGY=redis for the strategy that needs Redis
load/compare.sh     # the three strategies
```

The rush was measured by the workflow `Rush` on GitHub's `ubuntu-latest` with four processors, k6 2.4.0, PostgreSQL 18.7 and the default settings, except that the limits for requests were off because all customers come from one address.
