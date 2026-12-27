import type { Seat } from '@/api/types';
import type { SaleState, Show } from '@/lib/show';
import { talkAbout, type Talk } from '@/lib/talk';
import { count, duration, places, placesInside } from '@/lib/words';
import type { Order } from './order';

interface Facts {
  show: Show;
  sale: SaleState;
  order: Order;
  byId: ReadonlyMap<string, Seat>;
  /** How many seats the customer can still choose. */
  limit: number;
  tickets: number;
  /** Whether a pass is needed and there is none that is still good. */
  isPassOver: boolean;
  /** Categories in the order of the event, and how many seats each has left. */
  left: readonly (readonly [category: string, seats: number])[];
}

/** What is said while choosing. What happened last goes before what is always true. */
export function talkWhileChoosing(facts: Facts): Talk {
  const { show, sale, order, byId, limit, tickets, isPassOver, left } = facts;
  const n = order.picks.length;
  const seatsOf = (ids: readonly string[]) => ids.flatMap((id) => byId.get(id) ?? []);
  const { note } = order;
  const backOnSale = (ids: readonly string[]) =>
    `${places(seatsOf(ids))} ${ids.length === 1 ? 'is' : 'are'} on sale again.`;

  switch (note?.kind) {
    case 'refused':
      return {
        head: 'No seats were held',
        hint: `Someone else just took ${placesInside(seatsOf(note.lost))}. ${
          n ? `You can still hold the other ${n === 1 ? 'one' : n}.` : 'Choose another seat.'
        }`,
        tone: 'alert',
      };
    case 'expired':
      return {
        head: 'Your time ran out',
        hint: `${backOnSale(note.seats)} You have not paid anything.`,
        tone: 'warn',
      };
    case 'released':
      return {
        head: 'Seats released',
        hint: `${backOnSale(note.seats)} ${
          isPassOver ? 'To choose others, join the line again.' : 'Choose others when you are ready.'
        }`,
      };
  }
  if (sale === 'NOT_YET_OPEN') {
    return { head: 'The sale has not opened yet', hint: `It opens on ${show.opens}.` };
  }
  if (sale === 'CLOSED') {
    return { head: 'The sale is over', hint: 'Seats for this show cannot be bought any more.' };
  }
  if (isPassOver) {
    return {
      head: 'Your pass expired',
      hint: 'No seats are held for you. You can join again at the end of the line.',
      tone: 'warn',
    };
  }
  switch (note?.kind) {
    case 'gone':
      return {
        head: note.lost.length === 1 ? 'One of your seats is gone' : 'Some of your seats are gone',
        hint: `Someone else just took ${placesInside(seatsOf(note.lost))}. ${
          n ? `You still have ${count(n, 'seat')} chosen.` : 'Choose another seat.'
        }`,
        tone: 'warn',
      };
    case 'limit':
      return {
        head: limit === 1 ? 'You have your seat' : `You have your ${limit} seats`,
        hint: 'That is the limit for this show. Take one out to choose another.',
      };
    case 'problem':
      if (note.problem.code !== 'purchase_limit') {
        return talkAbout(note.problem);
      }
  }
  if (limit <= 0 || note?.kind === 'problem') {
    return {
      head: limit <= 0 ? 'You have all your tickets' : 'That is more than you can buy',
      hint: `You have ${count(tickets, 'ticket')} for this show already. Each person can have ${show.seatsPerCustomer}.`,
    };
  }
  if (left.every(([, seats]) => seats === 0) && n === 0) {
    return {
      head: 'No seats left right now',
      hint: 'Seats held by other people go back on sale if they are not paid for in time.',
    };
  }
  const time = duration(show.holdSeconds);
  if (n > 0) {
    return {
      head: `${count(n, 'seat')} chosen, not held yet`,
      hint:
        n === 1
          ? `We hold it for ${time} while you pay.`
          : `We hold all of them together for ${time} while you pay, or none.`,
    };
  }
  const empty = left.filter(([, seats]) => seats === 0).map(([category]) => category);
  return {
    head: limit === 1 ? 'Choose a seat' : `Choose up to ${limit} seats`,
    hint:
      tickets > 0
        ? `You have ${count(tickets, 'ticket')} for this show already. Each person can have ${show.seatsPerCustomer}.`
        : empty.length > 0
          ? `No seats are left in ${list(empty)}. The other areas still have some.`
          : limit === 1
            ? `We hold it for ${time} while you pay.`
            : `We hold all of them together for ${time} while you pay, or none.`,
  };
}

function list(names: readonly string[]): string {
  return names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names.at(-1) ?? ''}`;
}
