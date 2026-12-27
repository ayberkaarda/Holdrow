# Comparison of the hold strategies

Three ways to hold seats are built in, and `HOLDROW_HOLD_STRATEGY` chooses one. [ADR-0002](adr/0002-hold-strategies.md) explains how they work. This page says how fast they are and why `optimistic` is the default.

## Result

Two runs on different machines of the same kind. The second one was slower for everything.

| Contention | Strategy | Held/s | Refused/s | Conflicts | Held: p50 / p95 / p99 ms | Refused: p50 / p95 / p99 ms |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| **First run** | | | | | | |
| low | pessimistic | 390 | 18 | 4.6 % | 88.0 / 250.3 / 363.9 | 80.8 / 235.6 / 319.4 |
| low | optimistic | 498 | 28 | 5.3 % | 63.0 / 191.5 / 292.6 | 52.8 / 205.8 / 314.6 |
| low | redis | 498 | 32 | 6.0 % | 81.3 / 190.2 / 275.4 | 61.2 / 159.1 / 223.6 |
| high | pessimistic | 70 | 904 | 92.8 % | 45.9 / 136.7 / 205.8 | 36.9 / 121.1 / 185.1 |
| high | optimistic | 90 | 1354 | 93.8 % | 21.7 / 68.2 / 112.3 | 11.1 / 55.7 / 95.6 |
| high | redis | 94 | 1444 | 93.8 % | 14.9 / 56.5 / 78.8 | 9.2 / 38.0 / 57.5 |
| **Second run** | | | | | | |
| low | pessimistic | 349 | 16 | 4.4 % | 98.3 / 305.2 / 473.8 | 88.3 / 291.1 / 437.6 |
| low | optimistic | 337 | 17 | 4.8 % | 102.0 / 331.8 / 492.8 | 89.7 / 331.0 / 496.2 |
| low | redis | 265 | 16 | 6.0 % | 184.1 / 406.0 / 531.8 | 141.0 / 350.0 / 512.1 |
| high | pessimistic | 56 | 680 | 92.3 % | 70.3 / 223.1 / 337.2 | 59.6 / 205.1 / 323.2 |
| high | optimistic | 59 | 952 | 94.0 % | 51.5 / 152.1 / 226.2 | 33.5 / 118.8 / 196.9 |
| high | redis | 56 | 1033 | 94.8 % | 61.8 / 133.9 / 167.4 | 32.3 / 81.9 / 105.2 |

No request failed.

- **When many want the same seats, row locks are the slowest.** In both runs the other two gave 40 to 60 % more refusals in a second, and faster ones. With row locks each refused request adds a hold, waits for the lock and rolls everything back. The other two refuse without a transaction.
- **Redis shortens the slow end of refusals further**: the p99 was 58 instead of 96 ms, and 105 instead of 197 ms.
- **With little contention no strategy is clearly better.** `optimistic` was 28 % ahead of `pessimistic` in the first run and 3 % behind in the second. `redis` adds a round trip for everybody, and the median of a hold was higher than with `optimistic` in both runs.
- **`optimistic` is the default.** It gets most of the gain without another system to run. Redis can also refuse a free seat for up to three seconds if it did not hear that the seat was given back. Whoever expects a long rush for a few seats can switch.

## How it was measured

- 100 customers in a closed loop: hold two random seats, keep them for 50 ms, give them back. After a refusal they wait 50 ms, too. Low contention is 5,000 seats of ten events, high contention is 20 seats of one event.
- The median of six rounds of 12 seconds. The strategies take turns, and each has a server of its own that is warmed up before.
- Everything ran on one GitHub runner on 27 December 2026: k6, three servers, PostgreSQL, Redis and Kafka. They share its processors, so the numbers compare the strategies and do not say what a real installation can do.
- The first round of a run was slower than the later ones, because the programs were not completely warm. The median leaves it out.
- After all rounds no seat was still held.

## Repeat it

```sh
load/compare.sh
```

It needs Docker and builds its own stack. A busy computer gives useless numbers: on one, the same strategy differed by a factor of four between rounds. The workflow `Strategies` runs it on a GitHub runner and puts the table into its summary.
