// Customers who hold two seats, keep them for a moment and give them back. LOAD is low (5,000 seats of ten events) or
// high (20 seats of one event). Prints one line of JSON.
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

const API = __ENV.API;
const SANDBOX = 'http://sandbox:8070';
const HIGH = __ENV.LOAD === 'high';
const CUSTOMERS = Number(__ENV.CUSTOMERS || 100);

const SECONDS = parseInt(__ENV.DURATION || '12s', 10);
const heldTime = new Trend('held_ms', true);
const refusedTime = new Trend('refused_ms', true);
const conflicts = new Rate('conflicts');
const held = new Counter('held');
const refused = new Counter('refused');
const failed = new Counter('failed');

export const options = {
  scenarios: { customers: { executor: 'constant-vus', vus: CUSTOMERS, duration: `${SECONDS}s`, gracefulStop: '5s' } },
  summaryTrendStats: ['med', 'p(95)', 'p(99)'],
};

const post = (url, body, token) =>
  http.post(url, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', ...(token && { Authorization: `Bearer ${token}` }) },
  });

export function setup() {
  const token = (subject, organizer) => post(`${SANDBOX}/tokens`, { subject, organizer }).json('accessToken');
  const organizer = token('organizer', true);
  const seats = [];
  for (let row = 0; row < 20; row++) {
    for (let number = 1; number <= 25; number++) {
      const name = String.fromCharCode(65 + row);
      seats.push({ id: `${name}${number}`, section: 'stalls', row: name, number, x: number * 26, y: row * 30, angle: 0 });
    }
  }
  const venue = post(`${API}/v1/venues`, { name: 'Load Hall', city: 'Norrhaven', seats }, organizer).json('id');
  const day = 24 * 3600 * 1000;
  const at = (offset) => new Date(Date.now() + offset).toISOString();
  const events = [];
  for (let i = 0; i < (HIGH ? 1 : 10); i++) {
    const created = post(`${API}/v1/events`, {
      venueId: venue, name: `Load ${i}`, doorsAt: at(30 * day), startsAt: at(31 * day),
      saleOpensAt: at(-day), saleClosesAt: at(30 * day), seatsPerCustomer: 4, holdSeconds: 480, currency: 'EUR',
      categories: [{ name: 'Stalls', amountMinor: 7200, sections: ['stalls'] }],
    }, organizer);
    if (created.status !== 201) throw new Error(created.body);
    events.push(created.json('id'));
  }
  const run = Date.now();
  const customers = [];
  for (let i = 0; i < CUSTOMERS; i++) customers.push(token(`load ${run} ${i}`, false));
  return { events, customers, seats: seats.map((seat) => seat.id).slice(0, HIGH ? 20 : seats.length) };
}

export default function (data) {
  const token = data.customers[__VU - 1];
  const any = (list) => list[Math.floor(Math.random() * list.length)];
  const first = any(data.seats);
  let second = any(data.seats);
  while (second === first) second = any(data.seats);
  const answer = post(`${API}/v1/events/${any(data.events)}/holds`, { seats: [first, second] }, token);
  conflicts.add(answer.status === 409);
  if (answer.status === 201) {
    held.add(1);
    heldTime.add(answer.timings.duration);
    sleep(0.05);
    const released = http.del(`${API}/v1/holds/${answer.json('id')}`, null, { headers: { Authorization: `Bearer ${token}` } });
    if (released.status !== 204) failed.add(1);
  } else if (answer.status === 409) {
    refused.add(1);
    refusedTime.add(answer.timings.duration);
    sleep(0.05);
  } else {
    failed.add(1);
  }
}

export function handleSummary({ metrics }) {
  const count = (name) => metrics[name]?.values.count ?? 0;
  const times = (name, prefix) => {
    const values = metrics[name]?.values ?? {};
    const of = (key) => Number((values[key] ?? 0).toFixed(1));
    return { [`${prefix}p50`]: of('med'), [`${prefix}p95`]: of('p(95)'), [`${prefix}p99`]: of('p(99)') };
  };
  return {
    stdout: `${JSON.stringify({
      strategy: __ENV.STRATEGY, load: __ENV.LOAD,
      // Not the rate of k6, which also counts the time that setup takes.
      heldPerSecond: Math.round(count('held') / SECONDS), refusedPerSecond: Math.round(count('refused') / SECONDS),
      conflicts: Number((100 * metrics.conflicts.values.rate).toFixed(1)),
      ...times('held_ms', 'held_'), ...times('refused_ms', 'refused_'), failed: count('failed'),
    })}\n`,
  };
}
