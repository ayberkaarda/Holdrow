import 'server-only';
import { headers } from 'next/headers';
import { cache } from 'react';
import type { Event, Hold, Place, Purchase, Seat, Availability } from '@/api/types';
import { problemOf, type Result } from '@/lib/problem';
import { clientAddress } from './address';
import { settings } from './settings';

/** Longer than the service waits for its database, so that its own answer arrives. */
export const TIMEOUT = 12_000;

/** What every request to the service carries. */
export function forwarded(from: Headers, token?: string): Headers {
  const sent = new Headers({ accept: 'application/json, application/problem+json' });
  const address = clientAddress(from, settings.proxies);
  if (address) {
    sent.set('x-forwarded-for', address);
  }
  if (token) {
    sent.set('authorization', `Bearer ${token}`);
  }
  return sent;
}

async function read<T>(path: string, init: RequestInit): Promise<Result<T>> {
  try {
    const response = await fetch(settings.api + path, { signal: AbortSignal.timeout(TIMEOUT), ...init });
    const text = await response.text();
    return response.ok
      ? { ok: true, data: JSON.parse(text) as T }
      : { ok: false, problem: problemOf(response.status, text, response.headers.get('retry-after')) };
  } catch {
    return { ok: false, problem: problemOf(0, '', null) };
  }
}

async function fresh<T>(path: string, token?: string): Promise<Result<T>> {
  return read(path, { cache: 'no-store', headers: forwarded(await headers(), token) });
}

export const events = () => fresh<{ items: Event[] }>('/v1/events?limit=200');

export const event = cache((id: string) => fresh<Event>(`/v1/events/${id}`));

/** Never changes, so this server keeps it and asks in its own name. */
export const seats = cache(async (event: string): Promise<Result<Seat[]>> => {
  const map = await read<{ seats: Seat[] }>(`/v1/events/${event}/seats`, { next: { revalidate: 3600 } });
  return map.ok ? { ok: true, data: map.data.seats } : map;
});

export const availability = (event: string) => fresh<Availability>(`/v1/events/${event}/availability`);
export const myHold = (event: string, token: string) => fresh<Hold>(`/v1/events/${event}/holds/mine`, token);
export const hold = (id: string, token: string) => fresh<Hold>(`/v1/holds/${id}`, token);
export const myPlace = (event: string, token: string) => fresh<Place>(`/v1/events/${event}/line/mine`, token);
export const purchase = (id: string, token: string) => fresh<Purchase>(`/v1/purchases/${id}`, token);

export const purchases = async (token: string): Promise<Result<Purchase[]>> => {
  const list = await fresh<{ items: Purchase[] }>('/v1/purchases?limit=100', token);
  return list.ok ? { ok: true, data: list.data.items } : list;
};
