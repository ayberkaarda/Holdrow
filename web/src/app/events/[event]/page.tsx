import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { Line } from '@/line/Line';
import { showOf } from '@/lib/show';
import { idOf, orNothing, settle } from '@/server/guard';
import { availability, event, myPlace, seats } from '@/server/service';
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
  return { title: found.ok ? `${found.data.name}: waiting room` : 'Waiting room' };
}

/** The way to the seats: through the waiting room if the event has one. */
export default async function WaitingRoom({ params }: Props) {
  const id = idOf((await params).event);
  const here = `/events/${id}`;
  const found = await event(id);
  if (!found.ok) {
    return <FailedPage problem={settle(found.problem, here)} />;
  }
  const show = showOf(found.data, settings.zone);
  if (show.admittedPerMinute === null) {
    redirect(`${here}/seats`);
  }
  const customer = await session();
  const [place, now, map] = await Promise.all([
    customer ? myPlace(id, customer.token).then(orNothing) : null,
    availability(id),
    seats(id),
  ]);
  if (place && !place.ok) {
    return <FailedPage problem={settle(place.problem, here)} />;
  }
  if (!now.ok) {
    return <FailedPage problem={settle(now.problem, here)} />;
  }
  const all = map.ok ? map.data.length : null;
  return (
    <Fresh made={now.data.asOf}>
      <Line
        bar={<Bar />}
        show={show}
        perMinute={show.admittedPerMinute}
        start={place?.data ?? null}
        isSignedIn={customer !== null}
        seats={all === null ? null : { all, free: all - now.data.held.length - now.data.sold.length }}
        now={now.data.asOf}
      />
    </Fresh>
  );
}
