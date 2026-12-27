import type { components } from '../src/api/schema';

type Event = components['schemas']['Event'];

const API = process.env['API'] ?? 'http://localhost:28081';
const SANDBOX = process.env['SANDBOX'] ?? 'http://localhost:28070';

/** Another customer or an organizer, who does not use the shop. */
export async function call<T>(method: string, path: string, who?: string, body?: object): Promise<T> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' };
  if (who) {
    const answer = await fetch(`${SANDBOX}/tokens`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ subject: who, organizer: who === 'organizer' }),
    });
    headers['Authorization'] = `Bearer ${((await answer.json()) as { accessToken: string }).accessToken}`;
  }
  const answer = await fetch(`${API}/v1${path}`, {
    method,
    headers,
    ...(body && { body: JSON.stringify(body) }),
  });
  if (!answer.ok) {
    throw new Error(`${method} ${path}: ${answer.status} ${await answer.text()}`);
  }
  return (answer.status === 204 ? undefined : await answer.json()) as T;
}

let count = 0;

export const newName = () => `Test ${Date.now().toString(36)} ${++count}`;

/** A show of its own for each test, in the hall of the sample data. */
export async function newShow(more: object = {}): Promise<Event> {
  const { items } = await call<{ items: Event[] }>('GET', '/events');
  const sample = items.find((event) => event.venue.name === 'Vester Hall');
  if (!sample) {
    throw new Error('The sample data is missing: docker compose run --rm seed');
  }
  const day = 86_400_000;
  const at = (ms: number) => new Date(Date.now() + ms).toISOString();
  return await call<Event>('POST', '/events', 'organizer', {
    venueId: sample.venue.id,
    name: 'Tevren, a test',
    doorsAt: at(90 * day),
    startsAt: at(90 * day + 3_600_000),
    saleOpensAt: at(-60_000),
    saleClosesAt: at(90 * day),
    seatsPerCustomer: 4,
    holdSeconds: 480,
    currency: 'EUR',
    categories: [
      { name: 'Front stalls', amountMinor: 9_600, sections: ['front'] },
      { name: 'Stalls', amountMinor: 7_200, sections: ['stalls'] },
      { name: 'Side balcony', amountMinor: 5_800, sections: ['side'] },
      { name: 'Rear balcony', amountMinor: 3_800, sections: ['rear'] },
    ],
    ...more,
  });
}
