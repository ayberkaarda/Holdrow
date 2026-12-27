'use client';

import { useIsAlive } from '@/lib/hooks';

/**
 * A time of day where the customer is, which only the browser knows. Until then its place is kept, and nothing moves
 * when it comes.
 */
export function LocalTime({ at, className }: { at: string | number; className?: string | undefined }) {
  const isAlive = useIsAlive();
  const date = new Date(at);
  return (
    <time dateTime={date.toISOString()} className={className} suppressHydrationWarning>
      {isAlive ? localTime(date) : '\u2007\u2007:\u2007\u2007'}
    </time>
  );
}

/** The same with the day, for something that happened. */
export function LocalDay({ at }: { at: string }) {
  const isAlive = useIsAlive();
  return (
    <time dateTime={at} suppressHydrationWarning>
      {isAlive ? `${day.format(new Date(at))}, ${localTime(new Date(at))}` : '\u2007'}
    </time>
  );
}

const day = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'long', year: 'numeric' });

const format = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });

export function localTime(date: Date): string {
  return format.format(date);
}
