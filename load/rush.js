// The moment when a sale opens: every customer looks at the hall, wants two seats next to each other, takes others if
// somebody was faster, pays, and waits for the tickets. With ROOM they wait in line first. Prints one line of JSON.
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const API = 'http://server:8080';
const SANDBOX = 'http://sandbox:8070';
const CUSTOMERS = Number(__ENV.CUSTOMERS || 5000);
const ARRIVE = Number(__ENV.ARRIVE || 10);
const SIGN_IN = CUSTOMERS / 250;
const ROOM = Number(__ENV.ROOM || 0);

const looked = new Trend('looked_ms', true);
const held = new Trend('held_ms', true);
const refused = new Trend('refused_ms', true);
const bought = new Trend('bought_ms', true);
const finished = new Trend('finished_ms', true);
const outcomes = {};
for (const name of ['bought', 'sold_out', 'gave_up', 'not_paid']) outcomes[name] = new Counter(name);
const failures = { 0: new Counter('no_answer'), 429: new Counter('too_many'), 503: new Counter('busy') };
const failed = new Counter('failed');
const attempts = new Counter('attempts');

export const options = {
  scenarios: { rush: { executor: 'per-vu-iterations', vus: CUSTOMERS, iterations: 1, maxDuration: '10m' } },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

const headers = (token, more) => ({
  headers: { 'Content-Type': 'application/json', ...(token && { Authorization: `Bearer ${token}` }), ...more },
  timeout: '60s',
});
const post = (url, body, token, more) => http.post(url, JSON.stringify(body), headers(token, more));
const get = (url, token) => http.get(url, headers(token));

/** Notes everything that is neither a success nor a fair refusal. */
function check(answer) {
  if (answer.status !== 409 && (answer.status === 0 || answer.status >= 400)) (failures[answer.status] || failed).add(1);
  return answer;
}

export function setup() {
  const organizer = post(`${SANDBOX}/tokens`, { subject: 'organizer', organizer: true }).json('accessToken');
  const venue = get(`${API}/v1/events`).json('items.0.venue.id');
  const at = (days) => new Date(Date.now() + days * 24 * 3600 * 1000).toISOString();
  const created = post(`${API}/v1/events`, {
    venueId: venue, name: 'Rush', doorsAt: at(90), startsAt: at(91), saleOpensAt: at(-1), saleClosesAt: at(89),
    seatsPerCustomer: 4, holdSeconds: 480, currency: 'EUR', ...(ROOM && { admittedPerMinute: ROOM }),
    categories: [{ name: 'All', amountMinor: 5000, sections: ['front', 'stalls', 'side', 'rear'] }],
  }, organizer);
  if (created.status !== 201) throw new Error(created.body);
  const event = created.json('id');
  const seats = get(`${API}/v1/events/${event}/seats`).json('seats').map((seat) => seat.id);
  // k6 gives every customer a copy of this, so it must stay small.
  return { event, seats, run: Date.now() };
}

/** The hall in the order of its rows: neighbours in the list sit next to each other, except at the end of a row. */
function choose(seats, taken) {
  const start = Math.floor(Math.random() * seats.length);
  let single;
  for (let i = 0; i < seats.length; i++) {
    const seat = seats[(start + i) % seats.length];
    if (taken.has(seat)) continue;
    const next = seats[(start + i + 1) % seats.length];
    if (!taken.has(next)) return [seat, next];
    single = single || seat;
  }
  return single && [single];
}

function pass(event, token) {
  let isInLine = false;
  for (;;) {
    const place = check(isInLine ? get(`${API}/v1/events/${event}/line/mine`, token) : post(`${API}/v1/events/${event}/line`, {}, token));
    if (place.status === 200) {
      isInLine = true;
      if (place.json('state') === 'ADMITTED') return place.json('pass');
    }
    sleep((place.status === 200 && place.json('askAgainSeconds')) || 2);
  }
}

function buy({ event, seats }, token) {
  const more = ROOM ? { 'Holdrow-Pass': pass(event, token) } : {};
  const begin = Date.now();
  let hold;
  let sure = 0;
  for (let attempt = 0; attempt < 40 && !hold; attempt++) {
    const availability = check(get(`${API}/v1/events/${event}/availability`));
    if (availability.status !== 200) {
      sleep(1);
      continue;
    }
    looked.add(availability.timings.duration);
    const sold = availability.json('sold');
    const wanted = choose(seats, new Set([...sold, ...availability.json('held')]));
    if (!wanted) {
      // Held seats may come back, but here nobody gives them back.
      if (++sure === 2) return 'sold_out';
      sleep(1);
      continue;
    }
    // People need a moment, and that is when somebody else is faster.
    sleep(0.5 + Math.random());
    attempts.add(1);
    const answer = check(post(`${API}/v1/events/${event}/holds`, { seats: wanted }, token, more));
    if (answer.status === 201 || answer.status === 200) {
      held.add(answer.timings.duration);
      hold = answer.json('id');
    } else if (answer.status === 409) {
      refused.add(answer.timings.duration);
    }
  }
  if (!hold) return 'gave_up';
  let purchase;
  for (let i = 0; i < 10 && !(purchase && purchase.status < 300 && purchase.status); i++) {
    if (i) sleep(1);
    purchase = check(post(`${API}/v1/holds/${hold}/purchase`, { paymentMethod: 'card_ok' }, token));
  }
  if (purchase.status === 0 || purchase.status >= 300) return 'not_paid';
  for (let i = 0; i < 120; i++) {
    const now = check(get(`${API}/v1/purchases/${purchase.json('id')}`, token));
    if (now.status === 200 && now.json('state') === 'CONFIRMED') {
      bought.add(Date.now() - begin);
      return 'bought';
    }
    sleep(0.5);
  }
  return 'not_paid';
}

export default function (data) {
  // Everybody has signed in before the sale opens.
  sleep(Math.random() * SIGN_IN);
  let signedIn = check(post(`${SANDBOX}/tokens`, { subject: `rush ${data.run} ${__VU}` }));
  for (let i = 0; i < 10 && signedIn.status !== 200; i++) {
    sleep(1);
    signedIn = check(post(`${SANDBOX}/tokens`, { subject: `rush ${data.run} ${__VU}` }));
  }
  const token = signedIn.json('accessToken');
  sleep(Math.max(0, SIGN_IN + 5 - (Date.now() - data.run) / 1000) + Math.random() * ARRIVE);
  const begin = Date.now();
  outcomes[buy(data, token)].add(1);
  finished.add(Date.now() - begin);
}

export function handleSummary({ metrics }) {
  const count = (name) => metrics[name]?.values.count ?? 0;
  const times = (name) => {
    const values = metrics[name]?.values ?? {};
    return ['med', 'p(95)', 'p(99)', 'max'].map((key) => Math.round(values[key] ?? 0));
  };
  return {
    stdout: `${JSON.stringify({
      customers: CUSTOMERS, arriveWithin: ARRIVE, room: ROOM,
      bought: count('bought'), soldOut: count('sold_out'), gaveUp: count('gave_up'), notPaid: count('not_paid'),
      lost: CUSTOMERS - ['bought', 'sold_out', 'gave_up', 'not_paid'].reduce((sum, name) => sum + count(name), 0),
      attempts: count('attempts'), 
      busy: count('busy'), noAnswer: count('no_answer'), tooMany: count('too_many'), failed: count('failed'),
      requests: count('http_reqs'), look: times('looked_ms'), hold: times('held_ms'), refuse: times('refused_ms'),
      ticket: times('bought_ms'), finished: times('finished_ms'),
    })}\n`,
  };
}
