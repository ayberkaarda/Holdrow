/** What the sandbox knows instead of real cards. */
export const CARDS = [
  { method: 'card_ok', name: 'Works', text: 'The payment goes through at once.' },
  {
    method: 'card_declined',
    name: 'Declined',
    text: 'The bank says no. You can try another.',
  },
  { method: 'card_slow', name: 'Slow', text: 'The payment takes 3 seconds.' },
  {
    method: 'card_timeout',
    name: 'Late answer',
    text: 'The answer gets lost. We ask again.',
  },
  {
    method: 'card_broken',
    name: 'Fails twice',
    text: 'Two attempts break down. We try again.',
  },
] as const;

export type Method = (typeof CARDS)[number]['method'];
