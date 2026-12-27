#!/bin/sh
# 5,000 customers for 500 seats, without and with a waiting room. Prints one line of JSON for each run and checks that
# every seat was sold once. Starts and removes a stack of its own.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=holdrow-rush
compose() { docker compose --progress quiet -f docker-compose.yml -f load/stack.yml "$@"; }
out=$(mktemp)
trap 'rm -f "$out"; compose --profile load down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait server
compose run --rm seed >/dev/null
rush() { # customers, people each minute from the waiting room or 0
  compose run --rm -T -e CUSTOMERS="$1" -e ROOM="$2" k6 run --quiet --log-output=none /load/rush.js | grep '^{' >"$out"
  cat "$out"
  grep -q '"lost":0,' "$out" || { echo "FAIL some customers disappeared" >&2; exit 1; }
  compose exec -T postgres psql -U postgres -d holdrow -Atc "
    select 'seats: ' || count(*) filter (where s.state = 'SOLD') || ' sold, ' || count(*) filter (where s.state = 'HELD')
           || ' held, ' || count(*) filter (where s.state = 'AVAILABLE') || ' free, '
           || (select count(*) from ticket t where t.event_id = e.id and t.state = 'VALID') || ' tickets'
      from (select id from event where name = 'Rush' order by id desc limit 1) e
      join event_seat s on s.event_id = e.id group by e.id" >"$out"
  cat "$out"
  # With enough customers, all of them. Never more, and never a ticket without a seat.
  grep -q '^seats: 500 sold, 0 held, 0 free, 500 tickets$' "$out" || [ "$1" -lt 1000 ] || { echo "FAIL" >&2; exit 1; }
}
# So that the programs are warm.
rush 300 0 >/dev/null
for room in ${ROOMS:-0 3000}; do rush "${CUSTOMERS:-5000}" "$room"; done
