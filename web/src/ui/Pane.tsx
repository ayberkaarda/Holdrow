import type { ReactNode } from 'react';
import { nameSize, type Show } from '@/lib/show';
import css from './Pane.module.css';

interface Props {
  bar: ReactNode;
  show: Show;
  /** The name of the show is the heading of the page, unless the page has a more important one. */
  isHeading?: boolean;
  /** For the column at the right, which is a panel at the bottom of a phone. */
  side: ReactNode;
  sideLabel: string;
  children: ReactNode;
}

/** What all pages about one show look like. */
export function Pane({ bar, show, isHeading = false, side, sideLabel, children }: Props) {
  const Name = isHeading ? 'h1' : 'p';
  return (
    <div className={css.pane}>
      <header className={css.top}>
        {bar}
        <div className={css.show}>
          <Name className={css.name} data-size={nameSize(show.name)}>
            {show.name}
          </Name>
          <p className={css.long}>{show.when}</p>
          <p className={css.long}>
            {show.venue.name}, {show.venue.city}
          </p>
          <p className={css.short}>
            {show.whenShort}. {show.venue.name}
          </p>
        </div>
      </header>
      <main className={css.main}>{children}</main>
      <aside className={css.side} aria-label={sideLabel}>
        {side}
      </aside>
    </div>
  );
}
