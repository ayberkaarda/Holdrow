import type { Seat } from '@/api/types';

/** 21600 EUR becomes €216, and 9650 becomes €96.50. */
export function money(amountMinor: number, currency: string): string {
  const format = new Intl.NumberFormat('en-GB', { style: 'currency', currency });
  const digits = format.resolvedOptions().maximumFractionDigits ?? 2;
  const isWhole = amountMinor % 10 ** digits === 0;
  return new Intl.NumberFormat('en-GB', {
    style: 'currency',
    currency,
    minimumFractionDigits: isWhole ? 0 : digits,
    maximumFractionDigits: isWhole ? 0 : digits,
  }).format(amountMinor / 10 ** digits);
}

export function count(n: number, one: string, many = `${one}s`): string {
  return n === 1 ? `1 ${one}` : `${number(n)} ${many}`;
}

export function number(n: number): string {
  return new Intl.NumberFormat('en-GB').format(n);
}

/** 1st, 2nd, 3rd, 11th, 412th. */
export function ordinal(n: number): string {
  const ending = n % 100 >= 11 && n % 100 <= 13 ? 'th' : ({ 1: 'st', 2: 'nd', 3: 'rd' }[n % 10] ?? 'th');
  return number(n) + ending;
}

/** 480 becomes "8 minutes". */
export function duration(seconds: number): string {
  if (seconds < 120 && seconds % 60 !== 0) {
    return count(seconds, 'second');
  }
  const minutes = Math.floor(seconds / 60);
  const rest = seconds % 60;
  return count(minutes, 'minute') + (rest ? ` ${count(rest, 'second')}` : '');
}

export interface Group {
  title: string;
  seats: Seat[];
}

/** Seats of one row belong together: "Row G, seats 12, 13, 14". */
export function groups(seats: readonly Seat[]): Group[] {
  const rows = new Map<string, Seat[]>();
  for (const seat of seats) {
    const row = `${seat.section} ${seat.row}`;
    rows.set(row, [...(rows.get(row) ?? []), seat]);
  }
  return [...rows.values()].map((row) => ({
    title: `Row ${row[0]?.row ?? ''}, ${row.length > 1 ? 'seats' : 'seat'} ${row.map((seat) => seat.number).join(', ')}`,
    seats: row,
  }));
}

/** All seats in one phrase. */
export function places(seats: readonly Seat[]): string {
  return groups(seats)
    .map((group) => group.title)
    .join('; ');
}

/** The same in the middle of a sentence. */
export function placesInside(seats: readonly Seat[]): string {
  return places(seats).replace(/\bRow /g, 'row ');
}

/** The end of an ID, in the way people read numbers to each other. */
export function shortId(id: string): string {
  const end = id.replaceAll('-', '').slice(-8).toUpperCase();
  return `${end.slice(0, 4)} ${end.slice(4)}`;
}
