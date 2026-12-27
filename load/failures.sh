#!/bin/sh
# Lets people buy while the service is killed again and again and everything around it stops for a while. Then compares
# the money at the payment provider with the tickets. Needs a running stack with sample data; sets its own limits.
# Do not run it next to real data.
set -eu
cd "$(dirname "$0")/.."
KILLS=${KILLS:-6}
RUN=$(date +%s)
compose() { docker compose -f docker-compose.yml -f load/stack.yml "$@"; }
sql() { compose exec -T postgres psql -v ON_ERROR_STOP=1 -U postgres -d holdrow -qAt "$@"; }
SANDBOX=http://localhost:${HOLDROW_SANDBOX_PORT:-8070}
UNFINISHED="from purchase where state in ('PAYING', 'CANCELLING', 'REFUNDING')"

compose --progress quiet up -d --wait server
trap 'docker rm -f holdrow-buyers >/dev/null 2>&1 || true' EXIT
compose --progress quiet run --rm -T --name holdrow-buyers -e RUN="$RUN" -e DURATION=30m k6 run -q --log-output=none /load/failures.js &
buyers=$!
sleep 10
i=0
useful=0
while [ "$i" -lt "$KILLS" ]; do
  i=$((i + 1))
  # Not a request to stop: the process is gone in the middle of whatever it does.
  compose kill -s KILL server >/dev/null 2>&1
  [ "$(sql -c "select count(*) $UNFINISHED")" = 0 ] || useful=$((useful + 1))
  echo "kill $i left behind: $(sql -c "select coalesce(string_agg(n || ' ' || state, ', '), 'nothing') from
    (select state, count(*) as n $UNFINISHED group by state order by state) s")"
  compose up -d --wait server >/dev/null 2>&1
  sleep "$((3 + i % 4))"
done
for other in redis kafka postgres; do
  before=$(sql -c "select count(*) from purchase")
  compose stop -t 5 "$other" >/dev/null 2>&1
  sleep 8
  compose up -d --wait "$other" >/dev/null 2>&1
  echo "$other was away: $(($(sql -c "select count(*) from purchase") - before)) purchases began in the meantime"
  sleep 3
done
docker kill -s INT holdrow-buyers >/dev/null
wait "$buyers" || true

echo "Waiting until every purchase is finished and published"
left=1
for _ in $(seq 60); do
  left=$(sql -c "select (select count(*) $UNFINISHED) + (select count(*) from purchase_step where published_at is null)")
  [ "$left" = 0 ] && break
  sleep 3
done
[ "$left" = 0 ] || { echo "FAIL $left purchases or steps are left" >&2; exit 1; }

{
  echo "create temp table money (id uuid primary key, status text, amount bigint);"
  echo "copy money from stdin with (delimiter ' ');"
  curl -fsS "$SANDBOX/payments" | tr '{' '\n' \
    | sed -n 's/^"id":"\([^"]*\)","status":"\([A-Z]*\)","amountMinor":\([0-9]*\).*/\1 \2 \3/p' | awk 1
  echo '\.'
  cat <<'SQL'
\pset format aligned
\pset tuples_only off
select state, coalesce(reason, '') as reason, coalesce(m.status, 'never asked') as money, count(*)
  from purchase p left join money m using (id) group by 1, 2, 3 order by 1, 2, 3;
create temp table wrong as
select 'money without tickets' as what, m.id::text from money m left join purchase p using (id)
 where m.status = 'SUCCEEDED' and (p.state is distinct from 'CONFIRMED' or p.amount_minor <> m.amount)
union all
select 'tickets without money', p.id::text from purchase p left join money m using (id)
 where m.status is distinct from 'SUCCEEDED'
   and (p.state = 'CONFIRMED' or exists (select from ticket t where t.purchase_id = p.id and t.state = 'VALID'))
union all
select 'a payment that never ended', id::text from money where status = 'PENDING'
union all
-- The same seats three times: what was paid, what has a ticket, and what the hall says.
select 'paid ' || (paid.seat_id is not null) || ', ticket ' || (tickets.seat_id is not null) || ', sold '
         || (sold.seat_id is not null), id || ' ' || seat_id
  from (select p.id, s.seat_id from purchase p join seat_hold_seat s on s.hold_id = p.hold_id
         where p.state = 'CONFIRMED') paid
  full join (select purchase_id as id, seat_id from ticket where state = 'VALID') tickets using (id, seat_id)
  full join (select coalesce(p.id, s.hold_id) as id, s.seat_id
               from event_seat s left join purchase p on p.hold_id = s.hold_id and p.state = 'CONFIRMED'
              where s.state = 'SOLD') sold using (id, seat_id)
 where paid.seat_id is null or tickets.seat_id is null or sold.seat_id is null;
select * from wrong limit 20;
\pset tuples_only on
\pset format unaligned
select case when count(*) = 0 then 'ok   the money and the tickets agree' else 'FAIL ' || count(*) || ' mistakes' end from wrong;
SQL
} | sql | tee "${TMPDIR:-/tmp}/holdrow-failures.txt"
grep -q "^ok" "${TMPDIR:-/tmp}/holdrow-failures.txt" || exit 1
# Agreement about nothing proves nothing.
enough=$(sql -c "select count(*) filter (where p.state = 'CONFIRMED') >= 100 and count(*) filter (where p.state = 'REFUNDED') >= 30
  from purchase p join event e on e.id = p.event_id where e.name like 'Failures $RUN %'")
if [ "$enough" != t ] || [ "$useful" -lt "$KILLS" ]; then
  echo "FAIL too few purchases or kills for a test" >&2
  exit 1
fi
echo "ok   $useful kills hit purchases that were under way"
