import type { Availability, Hold, Place, Purchase } from '@/api/types';
import { ServerClock } from './clock';
import { problemOf, type Result } from './problem';

/** The time of the service. Every answer below that names it corrects this clock. */
export const clock = new ServerClock(() => performance.now());

async function send<T>(
  method: 'GET' | 'POST' | 'DELETE',
  path: string,
  { body, pass, timeOf }: { body?: unknown; pass?: string | null; timeOf?: (data: T) => string } = {},
): Promise<Result<T>> {
  const headers = new Headers();
  if (body !== undefined) {
    headers.set('content-type', 'application/json');
  }
  if (pass) {
    headers.set('Holdrow-Pass', pass);
  }
  const tell = clock.ask();
  try {
    const response = await fetch(`/api/v1/${path}`, {
      method,
      headers,
      body: body === undefined ? null : JSON.stringify(body),
      signal: AbortSignal.timeout(15_000),
    });
    const text = await response.text();
    if (!response.ok) {
      return { ok: false, problem: problemOf(response.status, text, response.headers.get('retry-after')) };
    }
    const data = (text ? JSON.parse(text) : null) as T;
    if (timeOf) {
      tell(timeOf(data));
    }
    return { ok: true, data };
  } catch {
    return { ok: false, problem: problemOf(0, '', null) };
  }
}

const now = (hold: Hold) => hold.now;

export const api = {
  availability: (event: string) =>
    send<Availability>('GET', `events/${event}/availability`, { timeOf: (seats) => seats.asOf }),
  hold: (event: string, seats: string[], pass: string | null) =>
    send<Hold>('POST', `events/${event}/holds`, { body: { seats }, pass, timeOf: now }),
  myHold: (event: string) => send<Hold>('GET', `events/${event}/holds/mine`, { timeOf: now }),
  findHold: (hold: string) => send<Hold>('GET', `holds/${hold}`, { timeOf: now }),
  release: (hold: string) => send<null>('DELETE', `holds/${hold}`),
  join: (event: string) => send<Place>('POST', `events/${event}/line`),
  myPlace: (event: string) => send<Place>('GET', `events/${event}/line/mine`),
  leave: (event: string) => send<null>('DELETE', `events/${event}/line/mine`),
  pay: (hold: string, paymentMethod: string) =>
    send<Purchase>('POST', `holds/${hold}/purchase`, { body: { paymentMethod } }),
  purchase: (id: string) => send<Purchase>('GET', `purchases/${id}`),
  purchases: () => send<{ items: Purchase[] }>('GET', 'purchases?limit=100'),
  cancel: (purchase: string) => send<Purchase>('POST', `purchases/${purchase}/cancel`),
};
