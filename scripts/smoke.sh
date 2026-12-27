#!/bin/sh
# Checks a running stack with sample data from the outside.
set -eu
API=${API:-http://localhost:${HOLDROW_PORT:-8080}}
SANDBOX=${SANDBOX:-http://localhost:${HOLDROW_SANDBOX_PORT:-8070}}
token() { # name
  curl -fsS "$SANDBOX/tokens" -H 'Content-Type: application/json' -d "{\"subject\":\"$1\"}" \
    | sed 's/.*"accessToken":"\([^"]*\)".*/\1/'
}
call() { # token, method, path, body
  curl -sS -X "$2" "$API$3" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' ${4:+--data "$4"}
}
expect() { # what, text, answer
  case "$3" in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: $3" >&2; exit 1 ;; esac
}
id=$(date +%s)
anna=$(token "anna-$id")
ben=$(token "ben-$id")
events=$(curl -fsS "$API/v1/events")
expect "an event is on sale" '"saleState":"OPEN"' "$events"
event=$(printf '%s' "$events" | sed 's/.*"items":\[{"id":"\([^"]*\)".*/\1/')
expect "the hall has 500 seats" 500 "$(curl -fsS "$API/v1/events/$event/seats" | grep -o '"number"' | wc -l)"
expect "holding seats needs a token" 401 \
  "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$API/v1/events/$event/holds" -d '{}')"
held=$(call "$anna" POST "/v1/events/$event/holds" '{"seats":["G12","G13"]}')
expect "Anna holds two seats" '"totalMinor":14400' "$held"
expect "Ben cannot have one of them" '"seats":["G13"]' \
  "$(call "$ben" POST "/v1/events/$event/holds" '{"seats":["G13","G14"]}')"
expect "both are shown as held" '"held":["G12","G13"]' "$(curl -fsS "$API/v1/events/$event/availability")"
hold=$(printf '%s' "$held" | sed 's/^{"id":"\([^"]*\)".*/\1/')
call "$anna" DELETE "/v1/holds/$hold"
held=$(call "$ben" POST "/v1/events/$event/holds" '{"seats":["G13","G14"]}')
expect "after Anna gave them back Ben gets his" '"state":"ACTIVE"' "$held"
hold=$(printf '%s' "$held" | sed 's/^{"id":"\([^"]*\)".*/\1/')
call "$ben" DELETE "/v1/holds/$hold"
