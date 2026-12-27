#!/bin/sh
# Vester Hall with 500 seats and one event on sale. Does nothing if the event is there.
set -eu
API=${API:-http://localhost:${HOLDROW_PORT:-8080}}
SANDBOX=${SANDBOX:-http://localhost:${HOLDROW_SANDBOX_PORT:-8070}}
if curl -fsS "$API/v1/events?limit=200" | grep -q '"name":"Tevren"'; then
  echo "Sample data is already there"
  exit 0
fi
token=$(curl -fsS "$SANDBOX/tokens" -H 'Content-Type: application/json' -d '{"subject":"organizer","organizer":true}' \
  | sed 's/.*"accessToken":"\([^"]*\)".*/\1/')
post() { # path; the body comes from the input
  curl -fsS "$API$1" -H "Authorization: Bearer $token" -H 'Content-Type: application/json' --data-binary @-
}
# Stalls and rear rows are arcs around one point behind the stage, side rows run straight along the walls.
hall() {
  awk 'function seat(section, row, n, x, y, angle) {
         printf "%s{\"id\":\"%s%d\",\"section\":\"%s\",\"row\":\"%s\",\"number\":%d,\"x\":%.1f,\"y\":%.1f,\"angle\":%.4f}",
                comma, row, n, section, row, n, x, y, angle; comma = "," }
       BEGIN { PITCH = 26; AISLE = 34; DEPTH = 1000; PI = 3.14159265358979
         printf "{\"name\":\"Vester Hall\",\"city\":\"Norrhaven\",\"seats\":[" }
       $1 == "side" { for (i = 0; i < 28; i++) { left = i < 14
           seat($1, $2, i + 1, (left ? -1 : 1) * $3, 99 + (i % 14) * PITCH, (left ? -1 : 1) * PI / 2) } next }
       { r = $3 + DEPTH; s = -(($4 + $5 + $6) * PITCH + 2 * AISLE) / 2; n = 0
         for (b = 4; b <= 6; b++) { for (i = 0; i < $b; i++) { a = (s + PITCH / 2) / r
             seat($1, $2, ++n, r * sin(a), r * cos(a) - DEPTH, -a); s += PITCH } s += AISLE } }
       END { print "]}" }' <<'ROWS'
front A 150 5 12 5
front B 180 6 12 6
front C 210 6 12 6
front D 240 7 12 7
stalls E 312 9 12 9
stalls F 342 9 12 9
stalls G 372 9 12 9
stalls H 402 9 12 9
stalls J 432 9 12 9
stalls K 462 9 12 9
stalls L 492 9 12 9
stalls M 522 9 12 9
rear N 606 12 12 12
rear P 636 12 12 12
rear Q 666 12 12 12
side S 468
side T 498
ROWS
}
venue=$(hall | post /v1/venues | sed 's/.*"id":"\([^"]*\)".*/\1/')
now=$(date -u +%s)
at() { # seconds from now
  date -u -d "@$((now + $1))" +%Y-%m-%dT%H:%M:%SZ
}
day=86400
# In 60 days in the evening: 20:00 in Central Europe in winter, 21:00 in summer.
show=$(((now / day + 60) * day + 19 * 3600 - now))
post /v1/events >/dev/null <<BODY
{"venueId":"$venue","name":"Tevren","doorsAt":"$(at $((show - 3600)))","startsAt":"$(at $show)",
 "saleOpensAt":"$(at -3600)","saleClosesAt":"$(at $((show - 3600)))","seatsPerCustomer":4,"holdSeconds":480,
 "currency":"EUR","categories":[
  {"name":"Front stalls","amountMinor":9600,"sections":["front"]},
  {"name":"Stalls","amountMinor":7200,"sections":["stalls"]},
  {"name":"Side balcony","amountMinor":5800,"sections":["side"]},
  {"name":"Rear balcony","amountMinor":3800,"sections":["rear"]}]}
BODY
# The second night has a waiting room.
post /v1/events >/dev/null <<BODY
{"venueId":"$venue","name":"Tevren, second night","doorsAt":"$(at $((show + day - 3600)))","startsAt":"$(at $((show + day)))",
 "saleOpensAt":"$(at -3600)","saleClosesAt":"$(at $((show + day - 3600)))","seatsPerCustomer":4,"holdSeconds":480,
 "admittedPerMinute":40,"currency":"EUR","categories":[
  {"name":"Front stalls","amountMinor":9600,"sections":["front"]},
  {"name":"Stalls","amountMinor":7200,"sections":["stalls"]},
  {"name":"Side balcony","amountMinor":5800,"sections":["side"]},
  {"name":"Rear balcony","amountMinor":3800,"sections":["rear"]}]}
BODY
echo "Sample data loaded"
