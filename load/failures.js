// Customers who buy, pay with cards of every kind and give half of their tickets back, whatever happens to the service.
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter } from 'k6/metrics';

const API = 'http://server:8080';
const SANDBOX = 'http://sandbox:8070';
const begun = new Counter('begun');
const CARDS = [
  'card_ok', 'card_ok', 'card_ok', 'card_ok', 'card_declined', 'card_slow', 'card_slow', 'card_broken',
  // The money is taken, and the answer comes too late for everybody.
  'card_timeout', 'card_timeout',
  // Holds of these events end after 30 seconds. This money comes later and has to go back if the seats are gone.
  'card_late_20', 'card_late_40',
];

export const options = {
  scenarios: {
    customers: {
      executor: 'constant-vus', vus: Number(__ENV.CUSTOMERS || 80), duration: __ENV.DURATION || '90s', gracefulStop: '10s',
    },
  },
};

const params = (token) => ({
  headers: { 'Content-Type': 'application/json', ...(token && { Authorization: `Bearer ${token}` }) },
  timeout: '5s',
});
const post = (url, body, token) => http.post(url, JSON.stringify(body), params(token));
const any = (list) => list[Math.floor(Math.random() * list.length)];

export function setup() {
  const organizer = post(`${SANDBOX}/tokens`, { subject: 'organizer', organizer: true }).json('accessToken');
  const venue = http.get(`${API}/v1/events`).json('items.0.venue.id');
  const at = (days) => new Date(Date.now() + days * 24 * 3600 * 1000).toISOString();
  const events = [];
  for (let i = 0; i < 6; i++) {
    const created = post(`${API}/v1/events`, {
      venueId: venue, name: `Failures ${__ENV.RUN} ${i}`, doorsAt: at(90), startsAt: at(91), saleOpensAt: at(-1), saleClosesAt: at(89),
      seatsPerCustomer: 4, holdSeconds: 30, currency: 'EUR',
      // Different prices, so that a wrong seat is also a wrong amount.
      categories: [
        { name: 'Front', amountMinor: 9600, sections: ['front'] }, { name: 'Stalls', amountMinor: 7200, sections: ['stalls'] },
        { name: 'Side', amountMinor: 5800, sections: ['side'] }, { name: 'Rear', amountMinor: 3800, sections: ['rear'] },
      ],
    }, organizer);
    if (created.status !== 201) throw new Error(created.body);
    events.push(created.json('id'));
  }
  const seats = http.get(`${API}/v1/events/${events[0]}/seats`).json('seats').map((seat) => seat.id);
  return { events, seats };
}

export default function ({ events, seats }) {
  sleep(Math.random());
  const token = post(`${SANDBOX}/tokens`, { subject: `failures ${__VU} ${__ITER}` }).json('accessToken');
  const first = Math.floor(Math.random() * seats.length);
  const wanted = seats.slice(first, first + 1 + Math.floor(Math.random() * 4));
  const hold = post(`${API}/v1/events/${any(events)}/holds`, { seats: wanted }, token);
  if (hold.status !== 201) return;
  // Some requests get no answer. Asking again must not begin a second payment.
  let purchase;
  for (let i = 0; i < 20 && !(purchase && purchase.status < 300); i++) {
    if (i) sleep(1);
    purchase = post(`${API}/v1/holds/${hold.json('id')}/purchase`, { paymentMethod: any(CARDS) }, token);
    if (purchase.status >= 400 && purchase.status < 500) return;
  }
  if (purchase.status >= 300 || purchase.status === 0) return;
  begun.add(1);
  sleep(1 + 3 * Math.random());
  if (Math.random() < 0.5) post(`${API}/v1/purchases/${purchase.json('id')}/cancel`, {}, token);
}

export function handleSummary({ metrics }) {
  return { stdout: `purchases begun: ${metrics.begun?.values.count ?? 0}\n` };
}
