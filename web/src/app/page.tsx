import Link from 'next/link';
import { count, money } from '@/lib/words';
import { nameSize, showOf, type Show } from '@/lib/show';
import { events } from '@/server/service';
import { settings } from '@/server/settings';
import { Big } from '@/ui/Big';
import { FailedPage } from '@/ui/FailedPage';
import { Page } from '@/ui/Page';
import css from './page.module.css';

export default async function Home() {
  const list = await events();
  if (!list.ok) {
    return <FailedPage problem={list.problem} />;
  }
  const shows = list.data.items.map((event) => showOf(event, settings.zone));
  return (
    <Page>
      <Big title="Hold the whole row.">
        Choose your seats. We hold all of them together while you pay, or none.
      </Big>
      {shows.length > 0 ? (
        <section aria-label="Shows">
          <ul className={css.shows}>
            {shows.map((show) => (
              <Row key={show.id} show={show} />
            ))}
          </ul>
        </section>
      ) : (
        <p className={css.none}>There are no shows at the moment.</p>
      )}
    </Page>
  );
}

function Row({ show }: { show: Show }) {
  const lowest = Math.min(...show.categories.map((category) => category.amountMinor));
  const hasLine = show.admittedPerMinute !== null && show.saleState !== 'CLOSED';
  return (
    <li>
      <Link
        href={show.admittedPerMinute === null ? `/events/${show.id}/seats` : `/events/${show.id}`}
        className={css.show}
        data-closed={show.saleState === 'CLOSED' || undefined}
      >
        <h2 className={css.name} data-size={nameSize(show.name)}>
          {show.name}
        </h2>
        <p className={css.facts}>
          <span>
            {show.day}, {show.starts}
          </span>
          <span>
            {show.venue.name}, {show.venue.city}
          </span>
        </p>
        <p className={css.price}>
          {show.saleState === 'CLOSED' || !Number.isFinite(lowest)
            ? ''
            : `From ${money(lowest, show.currency)}`}
        </p>
        <p className={css.state} data-state={show.saleState}>
          <span>{stateOf(show)}</span>
          {hasLine && (
            <span className={css.line}>
              Waiting room, {count(show.admittedPerMinute ?? 0, 'person', 'people')} a minute
            </span>
          )}
        </p>
      </Link>
    </li>
  );
}

function stateOf(show: Show): string {
  switch (show.saleState) {
    case 'OPEN':
      return 'On sale';
    case 'NOT_YET_OPEN':
      return `On sale from ${show.opens}`;
    case 'CLOSED':
      return 'The sale is over';
  }
}
