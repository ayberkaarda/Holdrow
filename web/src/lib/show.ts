import type { Event } from '@/api/types';
import { longDay, shortDay, time } from './dates';

/** An event with everything that is said about it. */
export interface Show extends Event {
  /** Saturday 13 March 2027, 20:00. Doors 19:00. */
  when: string;
  /** Sat 13 March 2027, 20:00 */
  whenShort: string;
  day: string;
  starts: string;
  doors: string;
  /** Friday 8 January 2027 at 10:00 */
  opens: string;
  closes: string;
}

export function showOf(event: Event, zone: string): Show {
  const starts = time(event.startsAt, zone);
  const doors = time(event.doorsAt, zone);
  const day = longDay(event.startsAt, zone);
  return {
    ...event,
    when: `${day}, ${starts}. Doors ${doors}.`,
    whenShort: `${shortDay(event.startsAt, zone)}, ${starts}`,
    day,
    starts,
    doors,
    opens: `${longDay(event.saleOpensAt, zone)} at ${time(event.saleOpensAt, zone)}`,
    closes: `${longDay(event.saleClosesAt, zone)} at ${time(event.saleClosesAt, zone)}`,
  };
}

export type SaleState = Event['saleState'];

/** The state of the sale at another moment than the one when the event was read. */
export function saleState(event: Pick<Event, 'saleOpensAt' | 'saleClosesAt'>, now: number): SaleState {
  if (now < Date.parse(event.saleOpensAt)) {
    return 'NOT_YET_OPEN';
  }
  return now < Date.parse(event.saleClosesAt) ? 'OPEN' : 'CLOSED';
}

/** Long names get smaller type. Decided by their length, so nothing moves after the page is there. */
export function nameSize(name: string): 'full' | 'long' | 'longer' | 'longest' {
  const word = Math.max(...name.split(/\s+/).map((part) => part.length));
  if (name.length > 70 || word > 30) {
    return 'longest';
  }
  if (name.length > 36 || word > 18) {
    return 'longer';
  }
  return name.length > 20 || word > 13 ? 'long' : 'full';
}
