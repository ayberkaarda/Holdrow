import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { ticketsFor } from '@/lib/purchase';
import { showOf } from '@/lib/show';
import { Seats } from '@/seats/Seats';
import { idOf, orNothing, settle } from '@/server/guard';
import { availability, event, myHold, myPlace, purchases, seats } from '@/server/service';
import { session } from '@/server/session';
import { settings } from '@/server/settings';
import { Bar } from '@/ui/Bar';
import { FailedPage } from '@/ui/FailedPage';
import { Fresh } from '@/ui/Fresh';

interface Props {
  params: Promise<{ event: string }>;
}

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const found = await event(idOf((await params).event));
  return { title: found.ok ? `${found.data.name}: seats` : 'Seats' };
}

export default async function SeatsPage({ params }: Props) {
  const id = idOf((await params).event);
  const here = `/events/${id}/seats`;
  const customer = await session();
  const [found, map, now, hold, bought] = await Promise.all([
    event(id),
    seats(id),
    availability(id),
    customer ? myHold(id, customer.token).then(orNothing) : null,
    customer ? purchases(customer.token) : null,
  ]);
  for (const result of [found, map, now, hold, bought]) {
    if (result && !result.ok) {
      return <FailedPage problem={settle(result.problem, here)} />;
    }
  }
  if (!found.ok || !map.ok || !now.ok) {
    return null;
  }
  const held = hold?.ok ? hold.data : null;
  if (held?.state === 'PAYING') {
    redirect(`/checkout/${held.id}`);
  }
  const show = showOf(found.data, settings.zone);
  let pass = null;
  if (show.admittedPerMinute !== null) {
    const place = customer ? await myPlace(id, customer.token).then(orNothing) : null;
    if (place && !place.ok) {
      return <FailedPage problem={settle(place.problem, here)} />;
    }
    const mine = place?.data;
    if (mine?.state === 'ADMITTED' && mine.pass && mine.passExpiresAt) {
      pass = { value: mine.pass, until: mine.passExpiresAt };
    } else if (!held && show.saleState !== 'CLOSED') {
      redirect(`/events/${id}`);
    }
  }
  return (
    <Fresh made={now.data.asOf}>
      <Seats
        // Signing in as somebody else, or getting a new pass, starts again.
        key={`${customer?.name ?? ''} ${pass?.until ?? ''}`}
        bar={<Bar />}
        show={show}
        map={map.data}
        start={{
          seats: now.data,
          hold: held,
          tickets: bought?.ok ? ticketsFor(id, bought.data) : 0,
          pass,
          isSignedIn: customer !== null,
        }}
      />
    </Fresh>
  );
}
