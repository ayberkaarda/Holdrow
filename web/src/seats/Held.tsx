'use client';

import type { Ref } from 'react';
import type { Hold } from '@/api/types';
import { clockFace } from '@/lib/clock';
import { useSecondsLeft } from '@/lib/hooks';
import { LocalTime } from '@/ui/LocalTime';
import column from '@/ui/Column.module.css';
import css from './Held.module.css';

interface Props {
  hold: Hold;
  title?: Ref<HTMLHeadingElement>;
  /** The time when the server made this page. */
  first: string;
  note?: string | null;
  onOver: () => void;
}

/** How long the seats stay held. */
export function Held({ hold, title, first, note = null, onOver }: Props) {
  // A hold that was made on this page is newer than the page.
  const newest = Date.parse(hold.now) > Date.parse(first) ? hold.now : first;
  const seconds = useSecondsLeft(hold.expiresAt, newest, onOver);
  const n = hold.seats.length;
  const isLast = seconds < 60;
  return (
    <div className={css.held} data-last={isLast || undefined}>
      <h2 ref={title} tabIndex={-1} className={css.title}>
        {isLast ? 'Less than a minute left' : n === 1 ? 'Your seat is held' : `Your ${n} seats are held`}
        <span className={css.stop}>.</span>
      </h2>
      {/* Not in the heading, which would have no name then. */}
      <p role="status" className={column.hidden}>
        {isLast && 'Less than a minute left to pay.'}
      </p>
      <p role="timer" aria-label="Time left" className={css.clock}>
        {clockFace(seconds)}
      </p>
      <p className={css.pay}>
        {note ?? (
          <>
            Pay by <LocalTime at={hold.expiresAt} />{' '}
            {n === 1 ? 'or it goes back on sale.' : 'or all of them go back on sale.'}
          </>
        )}
      </p>
    </div>
  );
}
