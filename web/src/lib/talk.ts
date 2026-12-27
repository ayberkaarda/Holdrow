import { isPassing, type Problem } from './problem';

/** What the customer reads about something that happened. */
export interface Talk {
  head: string;
  hint: string;
  tone?: 'alert' | 'warn';
}

/** What a problem means for the customer, and what to do about it. */
export function talkAbout(problem: Problem): Talk {
  const { code, retryAfter } = problem;
  const wait = retryAfter && retryAfter > 1 ? `in ${retryAfter} seconds` : 'in a moment';
  switch (code) {
    case 'rate_limited':
      return {
        head: 'Too many requests at once',
        hint: `Nothing was changed. Please try again ${wait}.`,
        tone: 'warn',
      };
    case 'busy':
      return {
        head: 'A lot of people are here right now',
        hint: `Nothing was changed. Please try again ${wait}.`,
        tone: 'warn',
      };
    case 'unauthenticated':
      return { head: 'Your session ran out', hint: 'Sign in again to go on.', tone: 'warn' };
    case 'hold_ended':
      return { head: 'Your time ran out', hint: 'The seats are on sale again.', tone: 'warn' };
    case 'payment_running':
      return {
        head: 'Your payment is still running',
        hint: 'Wait for its result before you choose other seats.',
        tone: 'warn',
      };
    case 'sale_closed':
      return { head: 'The sale is over', hint: 'You have not paid anything.' };
    case 'sale_not_open':
      return { head: 'The sale has not opened yet', hint: 'Nothing was held.' };
    case 'too_late':
      return { head: 'The doors are open', hint: 'Tickets cannot be cancelled any more. They stay valid.' };
    case 'not_confirmed':
      return { head: 'Nothing to cancel', hint: 'Only tickets that are paid for can be cancelled.' };
    default:
      return isPassing(problem)
        ? {
            head: 'We cannot reach the box office',
            hint: `We do not know whether it worked. Please try again ${wait}.`,
            tone: 'warn',
          }
        : {
            head: 'That did not work',
            hint: 'Please try again. If it stays like this, reload the page.',
            tone: 'warn',
          };
  }
}
