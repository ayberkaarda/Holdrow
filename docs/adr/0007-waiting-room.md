# ADR-0007: A waiting room in front of the sale

Status: accepted

## Context

When a sale opens, thousands of people come within seconds. Without a line, whoever has the fastest connection wins, and holding seats has to cope with everybody at once. An organizer should be able to let people in at a pace.

## Decision

- **The line is a table in PostgreSQL.** Joining gives a place from a sequence. One row for each customer and event means that several tabs do not give several places.
- **A job lets people in every second**, as many as the pace allows since the last time. It locks the room, so several instances together are not faster than one. What was not used is lost after two seconds. Otherwise everybody would go in at once after a time without a line.
- **Positions come from a list that each instance reads at most once in a second for each event.** Everybody in the line asks again and again, and one query answers all who are waiting. A position can be a second old. The answer also says when to ask again, later for those who are further behind.
- **A pass is a signed token** for one customer and one event. It is good for five minutes after going in. Whether it is real is checked without the database. Refusing somebody without a pass still takes two short queries: one for the event, and one because the seats may be theirs already. A pass that somebody else got is refused.
- **Only holding seats needs a pass.** Paying, giving back and looking do not. Who holds seats already gets the same hold for the same request, even if the pass has expired in the meantime.
- **Who leaves, or lets the pass expire, starts at the end.** Leaving does not take a pass back that was already given out. When it expires is decided by the clock of the database, which also said when it began.
- **Nobody goes in before the sale opens**, but everybody can join. The first to join is the first to go in.

Redis would also work for the line, but it may forget everything at any time (ADR-0002). Losing the line would be noticed by everybody in it.

## Consequences

- The secret for the passes must be the same for all instances. Changing it makes all passes invalid.
- One customer with several accounts has several places.
- The pace limits how many people come in, not how many are inside. If all of them stay for five minutes, there are five times as many as go in every minute.
