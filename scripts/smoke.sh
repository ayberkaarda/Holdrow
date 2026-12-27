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
state_of() { # token, purchase; waits until it is final
  for _ in $(seq 40); do
    answer=$(call "$1" GET "/v1/purchases/$2")
    case "$answer" in *'"state":"CONFIRMED"'* | *'"state":"FAILED"'* | *'"state":"REFUNDED"'*) break ;; esac
    sleep 0.5
  done
  printf '%s' "$answer"
}
buy() { # token, seat, card; prints the ID of the purchase
  hold=$(call "$1" POST "/v1/events/$event/holds" "{\"seats\":[\"$2\"]}" | sed 's/^{"id":"\([^"]*\)".*/\1/')
  call "$1" POST "/v1/holds/$hold/purchase" "{\"paymentMethod\":\"$3\"}" | sed 's/^{"id":"\([^"]*\)".*/\1/'
}
bought=$(buy "$anna" G12 card_slow)
expect "a slow payment gives a ticket" '"state":"CONFIRMED"' "$(state_of "$anna" "$bought")"
expect "the seat is sold" '"sold":["G12"]' "$(curl -fsS "$API/v1/events/$event/availability")"
refused=$(buy "$ben" G13 card_declined)
expect "a declined card gives none" '"reason":"DECLINED"' "$(state_of "$ben" "$refused")"
call "$anna" POST "/v1/purchases/$bought/cancel" >/dev/null
expect "a cancelled purchase is refunded" '"state":"REFUNDED"' "$(state_of "$anna" "$bought")"
expect "the provider knows about it" '"status":"REFUNDED"' \
  "$(curl -fsS "$SANDBOX/payments" | tr '{' '\n' | grep "$bought")"
# After the refusal Ben still holds the seat. Without this the next run would find it taken.
hold=$(call "$ben" GET "/v1/events/$event/holds/mine" | sed 's/^{"id":"\([^"]*\)".*/\1/')
call "$ben" DELETE "/v1/holds/$hold"
expect "nothing is left behind" '"held":[]' "$(curl -fsS "$API/v1/events/$event/availability")"
event=$(printf '%s' "$events" | sed 's/.*"id":"\([^"]*\)","name":"Tevren, second night".*/\1/')
expect "the second night needs a pass" '"code":"pass_required"' \
  "$(call "$anna" POST "/v1/events/$event/holds" '{"seats":["G12"]}')"
expect "Anna joins the line" '"perMinute":40' "$(call "$anna" POST "/v1/events/$event/line")"
for _ in $(seq 40); do
  place=$(call "$anna" GET "/v1/events/$event/line/mine")
  case "$place" in *'"state":"ADMITTED"'*) break ;; esac
  sleep 0.5
done
expect "Anna goes in" '"state":"ADMITTED"' "$place"
pass=$(printf '%s' "$place" | sed 's/.*"pass":"\([^"]*\)".*/\1/')
held=$(curl -sS "$API/v1/events/$event/holds" -H "Authorization: Bearer $anna" -H "Holdrow-Pass: $pass" \
  -H 'Content-Type: application/json' -d '{"seats":["G12"]}')
expect "with the pass Anna holds a seat" '"state":"ACTIVE"' "$held"
call "$anna" DELETE "/v1/holds/$(printf '%s' "$held" | sed 's/^{"id":"\([^"]*\)".*/\1/')"
