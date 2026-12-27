import type { Purchase } from '@/api/types';
import type { Step } from '@/ui/Steps';
import { count } from '@/lib/words';

interface Words {
  title: string;
  text: string;
  /** Only for something that is still going on, or that ended with money coming back. */
  steps?: Step[];
}

/** What became of a purchase, and why. */
export function talkAboutPurchase(purchase: Purchase, amount: string): Words {
  const { state, reason, seats } = purchase;
  const n = seats.length;
  const those = n === 1 ? 'Your seat' : `Your ${n} seats`;
  switch (state) {
    case 'PAYING':
      return {
        title: `Paying ${amount}`,
        text: 'This takes a few seconds. If you close the page, the payment goes on, and its result is under My tickets.',
        steps: [
          { text: `${those} ${n === 1 ? 'is' : 'are'} held`, state: 'done' },
          { text: 'Waiting for the payment provider', state: 'now' },
          { text: n === 1 ? 'Your ticket' : 'Your tickets', state: 'next' },
        ],
      };
    case 'CANCELLING':
      return {
        title: 'Stopping the payment',
        text: 'Your time ran out before we knew whether the payment worked. We make sure that you do not pay for nothing.',
        steps: [
          { text: 'Your time ran out', state: 'done' },
          { text: 'Stopping the payment', state: 'now' },
        ],
      };
    case 'CONFIRMED':
      return { title: n === 1 ? 'The seat is yours' : 'The seats are yours', text: '' };
    case 'FAILED':
      return reason === 'DECLINED'
        ? {
            title: 'The card was declined',
            text: 'You have not paid anything, and there are no tickets.',
          }
        : {
            title: 'Not paid in time',
            text: 'We did not know in time whether the payment worked, so it was stopped. You have not paid anything.',
          };
    case 'REFUNDING':
    case 'REFUNDED': {
      const isDone = state === 'REFUNDED';
      return {
        title: isDone ? `You got ${amount} back` : `${amount} is on its way back`,
        text: whyBack(reason, n),
        steps: [
          { text: firstStep(reason, n), state: 'done' },
          {
            text: isDone ? 'Money sent back' : 'Waiting for the payment provider',
            state: isDone ? 'done' : 'now',
          },
          { text: `You have ${amount} back`, state: isDone ? 'done' : 'next' },
        ],
      };
    }
  }
}

function whyBack(reason: Purchase['reason'], seats: number): string {
  switch (reason) {
    case 'CANCELLED_BY_CUSTOMER':
      return `You cancelled ${count(seats, 'ticket')}. ${seats === 1 ? 'It is' : 'They are'} not valid any more.`;
    case 'SEATS_ARE_GONE':
      return 'The payment arrived after your time had ended, and someone else had one of the seats by then. You get all of the money back.';
    case 'TIME_IS_OVER':
      return 'The payment arrived after the doors had opened. You get all of the money back.';
    default:
      return 'The payment was not for any tickets. You get all of the money back.';
  }
}

function firstStep(reason: Purchase['reason'], seats: number): string {
  return reason === 'CANCELLED_BY_CUSTOMER'
    ? `${count(seats, 'ticket')} cancelled`
    : reason === 'SEATS_ARE_GONE'
      ? 'The seats were gone'
      : 'The payment came too late';
}

/** In a list, in as few words as possible. */
export function stateInWords({ state, reason, tickets }: Purchase): string {
  switch (state) {
    case 'PAYING':
      return 'Paying';
    case 'CANCELLING':
      return 'Stopping the payment';
    case 'CONFIRMED':
      return count(tickets.length, 'ticket');
    case 'FAILED':
      return reason === 'DECLINED' ? 'Card declined' : 'Not paid in time';
    case 'REFUNDING':
      return 'Refund on its way';
    case 'REFUNDED':
      return 'Refunded';
  }
}
