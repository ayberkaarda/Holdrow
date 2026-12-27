import type { Seat } from '@/api/types';
import { groups } from '@/lib/words';
import css from './Lines.module.css';

export interface Line {
  seat: Seat;
  /** Ready to show. */
  price: string;
}

/** Each seat with its price. Only where there is room, see Sum. */
export function Lines({ lines }: { lines: readonly Line[] }) {
  return (
    <ul className={css.lines}>
      {lines.map(({ seat, price }) => (
        <li key={seat.id}>
          <span className={css.seat}>
            Row {seat.row}, seat {seat.number}
            <span>{seat.category}</span>
          </span>
          <span className={css.price}>{price}</span>
        </li>
      ))}
    </ul>
  );
}

export function Total({ text, label = 'Total' }: { text: string; label?: string }) {
  return (
    <p className={css.total}>
      <span>{label}</span>
      <span className={css.amount}>{text}</span>
    </p>
  );
}

/** The seats and their price in as little room as possible, for a phone. */
export function Sum({ lines, total }: { lines: readonly Line[]; total: string }) {
  const rows = groups(lines.map((line) => line.seat));
  const prices = new Map(lines.map((line) => [line.seat.id, line.price]));
  return (
    <div className={css.sum}>
      <div>
        {rows.map(({ title, seats }) => (
          <p key={title + (seats[0]?.section ?? '')} data-many={rows.length > 2 || undefined}>
            <strong>{title}</strong>{' '}
            <span>
              {seats[0]?.category}, {prices.get(seats[0]?.id ?? '')}
              {seats.length > 1 && ' each'}
            </span>
          </p>
        ))}
      </div>
      <p className={css.sumTotal}>{total}</p>
    </div>
  );
}
