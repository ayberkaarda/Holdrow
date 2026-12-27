import type { Availability, Hold, Seat } from '@/api/types';
import type { Problem } from '@/lib/problem';

/** What happened last, as far as the customer has to know. */
export type Note =
  | { kind: 'refused'; lost: string[] }
  /** Somebody took a chosen seat before anybody asked for it to be held. */
  | { kind: 'gone'; lost: string[] }
  | { kind: 'expired'; seats: string[] }
  | { kind: 'released'; seats: string[] }
  | { kind: 'limit' }
  | { kind: 'other-hold' }
  | { kind: 'problem'; problem: Problem };

export interface Order {
  /** The seats that are held, or null while choosing. */
  hold: Hold | null;
  /** In the order of the hall. */
  picks: string[];
  note: Note | null;
  held: ReadonlySet<string>;
  sold: ReadonlySet<string>;
}

export type Step =
  | { type: 'toggle'; seat: string; limit: number }
  | { type: 'look'; seats: Availability }
  | { type: 'restore'; seats: string[]; limit: number }
  | { type: 'held'; hold: Hold; isOther?: boolean }
  | { type: 'refused'; lost: string[] }
  | { type: 'problem'; problem: Problem }
  | { type: 'ended'; hold: string; how: 'expired' | 'released' };

export function firstOrder(seats: Availability, hold: Hold | null): Order {
  return { hold, picks: [], note: null, held: new Set(seats.held), sold: new Set(seats.sold) };
}

export function nextOrder(byId: ReadonlyMap<string, Seat>, order: Order, step: Step): Order {
  const isFree = (seat: string) => byId.has(seat) && !order.held.has(seat) && !order.sold.has(seat);
  switch (step.type) {
    case 'toggle': {
      if (order.hold) {
        return order;
      }
      if (order.picks.includes(step.seat)) {
        return { ...order, picks: order.picks.filter((seat) => seat !== step.seat), note: null };
      }
      if (!isFree(step.seat)) {
        return order;
      }
      if (order.picks.length >= step.limit) {
        return { ...order, note: { kind: 'limit' } };
      }
      return { ...order, picks: inOrder(byId, [...order.picks, step.seat]), note: null };
    }
    case 'restore':
      return order.hold || order.picks.length > 0
        ? order
        : { ...order, picks: inOrder(byId, step.seats.filter(isFree)).slice(0, step.limit) };
    case 'look': {
      const seen = { ...order, held: new Set(step.seats.held), sold: new Set(step.seats.sold) };
      const lost = order.hold ? [] : order.picks.filter((seat) => seen.held.has(seat) || seen.sold.has(seat));
      return lost.length > 0
        ? { ...seen, picks: without(order.picks, lost), note: { kind: 'gone', lost } }
        : seen;
    }
    case 'held':
      return {
        ...order,
        hold: step.hold,
        picks: [],
        note: step.isOther ? { kind: 'other-hold' } : null,
      };
    case 'refused':
      return {
        ...order,
        picks: without(order.picks, step.lost),
        note: { kind: 'refused', lost: step.lost },
        held: new Set([...order.held, ...step.lost.filter((seat) => !order.sold.has(seat))]),
      };
    case 'problem':
      return { ...order, note: { kind: 'problem', problem: step.problem } };
    case 'ended': {
      // The countdown and a look at the seats can both notice the end.
      if (order.hold?.id !== step.hold) {
        return order;
      }
      const seats = order.hold.seats.map((seat) => seat.id);
      return {
        ...order,
        hold: null,
        picks: [],
        note: { kind: step.how, seats },
        // They are on sale again. The next look says whether somebody has them already.
        held: new Set(without([...order.held], seats)),
      };
    }
  }
}

function without(seats: readonly string[], others: readonly string[]): string[] {
  const out = new Set(others);
  return seats.filter((seat) => !out.has(seat));
}

function inOrder(byId: ReadonlyMap<string, Seat>, picks: readonly string[]): string[] {
  const chosen = new Set(picks);
  return [...byId.keys()].filter((seat) => chosen.has(seat));
}

/** Whether somebody ended the hold elsewhere, for example in another tab. */
export function hasVanished(hold: Hold, seats: Availability): boolean {
  const known = new Set([...seats.held, ...seats.sold]);
  return Date.parse(seats.asOf) > Date.parse(hold.now) && hold.seats.some((seat) => !known.has(seat.id));
}
