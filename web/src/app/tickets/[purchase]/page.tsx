import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { showOf } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { PurchaseView } from '@/purchases/PurchaseView';
import { hallOf } from '@/seats/hall';
import { idOf, settle } from '@/server/guard';
import { event, purchase, seats } from '@/server/service';
import { session } from '@/server/session';
import { settings } from '@/server/settings';
import { Bar } from '@/ui/Bar';
import { FailedPage } from '@/ui/FailedPage';
import { Fresh } from '@/ui/Fresh';

export const metadata: Metadata = { title: 'Tickets' };

export default async function TicketPage({ params }: { params: Promise<{ purchase: string }> }) {
  const id = idOf((await params).purchase);
  const here = `/tickets/${id}`;
  const customer = await session();
  if (!customer) {
    redirect(signInAddress(here));
  }
  const bought = await purchase(id, customer.token);
  if (!bought.ok) {
    return <FailedPage problem={settle(bought.problem, here)} />;
  }
  const [found, map] = await Promise.all([event(bought.data.eventId), seats(bought.data.eventId)]);
  if (!found.ok || !map.ok) {
    const problem = found.ok ? map : found;
    return problem.ok ? null : <FailedPage problem={settle(problem.problem, here)} />;
  }
  const mine = new Set(bought.data.seats);
  return (
    <Fresh made={new Date().toISOString()}>
      <PurchaseView
        bar={<Bar />}
        show={showOf(found.data, settings.zone)}
        seats={hallOf(map.data).seats.filter((seat) => mine.has(seat.id))}
        start={bought.data}
      />
    </Fresh>
  );
}
