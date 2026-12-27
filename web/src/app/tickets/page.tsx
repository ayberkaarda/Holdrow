import type { Metadata } from 'next';
import Link from 'next/link';
import { redirect } from 'next/navigation';
import type { Purchase, Seat } from '@/api/types';
import { isUnderWay } from '@/lib/purchase';
import { showOf, type Show } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { money, places } from '@/lib/words';
import { stateInWords } from '@/purchases/talk';
import { hallOf } from '@/seats/hall';
import { settle } from '@/server/guard';
import { event, purchases, seats } from '@/server/service';
import { session } from '@/server/session';
import { settings } from '@/server/settings';
import { Big } from '@/ui/Big';
import { ButtonLink } from '@/ui/Button';
import { FailedPage } from '@/ui/FailedPage';
import { Fresh } from '@/ui/Fresh';
import { Page } from '@/ui/Page';
import { Refresh } from '@/ui/Refresh';
import css from './tickets.module.css';

export const metadata: Metadata = { title: 'My tickets' };

interface About {
  show: Show;
  seats: Seat[];
}

export default async function Tickets() {
  const customer = await session();
  if (!customer) {
    redirect(signInAddress('/tickets'));
  }
  const list = await purchases(customer.token);
  if (!list.ok) {
    return <FailedPage problem={settle(list.problem, '/tickets')} />;
  }
  const events = new Map<string, About>();
  await Promise.all(
    [...new Set(list.data.map((purchase) => purchase.eventId))].map(async (id) => {
      const [found, map] = await Promise.all([event(id), seats(id)]);
      if (found.ok && map.ok) {
        events.set(id, { show: showOf(found.data, settings.zone), seats: hallOf(map.data).seats });
      }
    }),
  );
  const current = list.data.filter((purchase) => purchase.state === 'CONFIRMED' || isUnderWay(purchase));
  const earlier = list.data.filter((purchase) => !current.includes(purchase));
  return (
    <Page>
      <Fresh made={new Date().toISOString()}>
        <Big title="My tickets" isLong>
          {current.length === 0 &&
            (earlier.length > 0 ? 'You have no tickets at the moment.' : 'You have no tickets yet.')}
        </Big>
        {current.length > 0 ? (
          <List purchases={current} events={events} label="Tickets" />
        ) : (
          <div>
            <ButtonLink href="/">See the shows</ButtonLink>
          </div>
        )}
        {earlier.length > 0 && (
          <section className={css.earlier}>
            <h2>Not paid or paid back</h2>
            <List purchases={earlier} events={events} label="Not paid or paid back" />
          </section>
        )}
        {current.some(isUnderWay) && <Refresh />}
      </Fresh>
    </Page>
  );
}

interface ListProps {
  purchases: Purchase[];
  events: ReadonlyMap<string, About>;
  label: string;
}

function List({ purchases, events, label }: ListProps) {
  return (
    <ul className={css.list} aria-label={label}>
      {purchases.map((purchase) => {
        const about = events.get(purchase.eventId);
        const chosen = new Set(purchase.seats);
        return (
          <li key={purchase.id}>
            <Link href={`/tickets/${purchase.id}`}>
              <p className={css.name}>{about?.show.name ?? 'Show'}</p>
              <p className={css.when}>{about?.show.whenShort}</p>
              <p className={css.seats}>
                {about
                  ? places(about.seats.filter((seat) => chosen.has(seat.id)))
                  : purchase.seats.join(', ')}
              </p>
              <p className={css.state} data-state={purchase.state}>
                {stateInWords(purchase)}
              </p>
              <p className={css.amount}>{money(purchase.totalMinor, purchase.currency)}</p>
            </Link>
          </li>
        );
      })}
    </ul>
  );
}
