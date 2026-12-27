#!/bin/sh
# Compares the hold strategies. Takes about five minutes after the images are built and prints a Markdown table with the
# median of the rounds, which should be a multiple of three. The strategies take turns, so whatever else the computer does hits all of them.
set -eu
cd "$(dirname "$0")/.."
ROUNDS=${ROUNDS:-3}
export COMPOSE_PROJECT_NAME=holdrow-load
compose() { docker compose -f docker-compose.yml -f load/compose.yml "$@"; }
run() { # strategy, load, duration
  compose run --rm --no-deps -e API="http://server-$1:8080" -e STRATEGY="$1" -e LOAD="$2" -e DURATION="$3" \
    k6 run --quiet /load/holds.js 2>>load/errors.log | grep '^{'
}
trap 'compose down -v >/dev/null 2>&1' EXIT
: >load/errors.log
: >load/results.jsonl
compose build --quiet migrate sandbox
compose up -d --wait server-pessimistic server-optimistic server-redis
for strategy in pessimistic optimistic redis; do
  run "$strategy" high 6s >/dev/null
  run "$strategy" low 6s >/dev/null
done
for round in $(seq "$ROUNDS"); do
  case $((round % 3)) in
    1) order="pessimistic optimistic redis" ;;
    2) order="optimistic redis pessimistic" ;;
    0) order="redis pessimistic optimistic" ;;
  esac
  for load in low high; do
    for strategy in $order; do run "$strategy" "$load" "${DURATION:-12s}" | tee -a load/results.jsonl; done
  done
done
compose exec -T postgres psql -U postgres -d holdrow -Atc "select 'seats still held: ' || count(*) from event_seat where state <> 'AVAILABLE'"
rows=$(wc -l <load/results.jsonl)
[ "$rows" -eq $((ROUNDS * 6)) ] || { echo "Only $rows of $((ROUNDS * 6)) runs have a result" >&2; exit 1; }
awk -f load/table.awk load/results.jsonl
