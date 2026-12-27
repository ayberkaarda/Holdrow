import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { Checkout } from '@/checkout/Checkout';
import { purchaseOf } from '@/lib/purchase';
import { showOf } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { hallOf } from '@/seats/hall';
import { idOf, settle } from '@/server/guard';
import { event, hold, purchases, seats } from '@/server/service';
import { session } from '@/server/session';
import { settings } from '@/server/settings';
import { Bar } from '@/ui/Bar';
import { FailedPage } from '@/ui/FailedPage';
import { Fresh } from '@/ui/Fresh';

export const metadata: Metadata = { title: 'Payment' };

export default async function CheckoutPage({ params }: { params: Promise<{ hold: string }> }) {
  const id = idOf((await params).hold);
  const here = `/checkout/${id}`;
  const customer = await session();
  if (!customer) {
    redirect(signInAddress(here));
  }
  const [held, bought] = await Promise.all([hold(id, customer.token), purchases(customer.token)]);
  if (!held.ok || !bought.ok) {
    const problem = held.ok ? bought : held;
    return problem.ok ? null : <FailedPage problem={settle(problem.problem, here)} />;
  }
  const [found, map] = await Promise.all([event(held.data.eventId), seats(held.data.eventId)]);
  if (!found.ok || !map.ok) {
    const problem = found.ok ? map : found;
    return problem.ok ? null : <FailedPage problem={settle(problem.problem, here)} />;
  }
  const mine = new Set(held.data.seats.map((seat) => seat.id));
  return (
    <Fresh made={held.data.now}>
      <Checkout
        bar={<Bar />}
        show={showOf(found.data, settings.zone)}
        seats={hallOf(map.data).seats.filter((seat) => mine.has(seat.id))}
        start={{ hold: held.data, purchase: purchaseOf(id, bought.data) }}
      />
    </Fresh>
  );
}
