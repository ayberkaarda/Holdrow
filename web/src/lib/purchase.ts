import type { Hold, Purchase } from '@/api/types';

/** Somebody is still working on it. */
export function isUnderWay({ state }: Pick<Purchase, 'state'>): boolean {
  return state === 'PAYING' || state === 'CANCELLING' || state === 'REFUNDING';
}

/** The newest attempt to pay for a hold. The list has the latest first. */
export function purchaseOf(hold: string, purchases: readonly Purchase[]): Purchase | null {
  return purchases.find((purchase) => purchase.holdId === hold) ?? null;
}

/** How many tickets the customer has for an event. */
export function ticketsFor(event: string, purchases: readonly Purchase[]): number {
  return purchases
    .filter((purchase) => purchase.eventId === event)
    .reduce((sum, purchase) => sum + purchase.tickets.length, 0);
}

/** Where a customer is on the way from held seats to tickets. Follows from what the service knows, so a reload is harmless. */
export type Stage =
  | 'choose' // a card
  | 'follow' // a payment or a refund, under way or finished
  | 'over'; // the seats are gone and nothing was paid

export function stageOf(hold: Hold, purchase: Purchase | null, isOver: boolean): Stage {
  if (purchase && purchase.state !== 'FAILED') {
    return 'follow';
  }
  return (hold.state === 'ACTIVE' || hold.state === 'PAYING') && !isOver ? 'choose' : 'over';
}

/** Milliseconds until the next look at a purchase. Most are finished within a second or two. */
export function nextLook(looks: number): number {
  return looks < 5 ? 700 : looks < 30 ? 1_500 : 5_000;
}
