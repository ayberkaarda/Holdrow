'use client';

import { count, number } from '@/lib/words';
import { LocalTime, localTime } from '@/ui/LocalTime';
import { useIsAlive } from '@/lib/hooks';
import { DOTS, dotsFor, drawn, type Drawing } from './dots';
import css from './LineFigure.module.css';

const LARGE: Drawing = {
  width: 908,
  height: 214,
  start: 9,
  column: 84.4,
  pitch: 16,
  radius: 5.2,
  own: 6.24,
  ring: 10.66,
};
const SMALL: Drawing = {
  width: 358,
  height: 88,
  start: 4,
  column: 32.9,
  pitch: 6.8,
  radius: 2.5,
  own: 3,
  ring: 6.75,
};

interface Props {
  position: number;
  perMinute: number;
  /** When it is about the customer's turn, in milliseconds. */
  turn: number;
  updated: number;
}

/** Everybody who is ahead, in the groups in which they go in. */
export function LineFigure({ position, perMinute, turn, updated }: Props) {
  const isAlive = useIsAlive();
  const dots = dotsFor(position, perMinute);
  const at = (column: number) =>
    isAlive ? localTime(new Date(turn - (dots.column - column) * dots.minutes * 60_000)) : '';
  const every = dots.minutes === 1 ? 'minute' : count(dots.minutes, 'minute');
  const label = `The line in groups of ${number(Math.round(dots.people * DOTS))}, one group every ${every}. You are in group ${dots.column + 1}, which goes in at about ${at(dots.column)}.`;
  const large = drawn(dots, LARGE);
  const small = drawn(dots, SMALL);
  return (
    <figure className={css.figure}>
      <figcaption>
        <span className={css.pace}>
          {perMinute === 1
            ? '1 person goes in every minute'
            : `${number(perMinute)} people go in every minute`}
          {dots.people >= 1.5 && (
            <span className={css.scale}>. Each dot is about {number(Math.round(dots.people))} people</span>
          )}
        </span>
        <span className={css.updated}>
          Updated <LocalTime at={updated} />
        </span>
      </figcaption>
      {(
        [
          [large, LARGE, css.large],
          [small, SMALL, css.small],
        ] as const
      ).map(([line, size, name]) => (
        <svg
          key={name}
          viewBox={`0 0 ${size.width} ${size.height}`}
          className={name}
          role="img"
          aria-label={label}
        >
          <path d={line.ahead} className={css.ahead} />
          <path d={line.behind} className={css.behind} />
          <path d={line.ring} className={css.ring} />
          <path d={line.own} className={css.own} />
          {size === LARGE ? (
            line.middles.map((x, i) => (
              <text key={x} x={x} y="196" textAnchor="middle" data-own={i === dots.column || undefined}>
                {at(i)}
              </text>
            ))
          ) : (
            <>
              {dots.column > 1 && (
                <text x="0" y="87">
                  {at(0)}
                </text>
              )}
              <text
                x={dots.column < 2 ? 0 : Math.min((line.middles[dots.column] ?? 0) + 14.4, 358)}
                y="87"
                textAnchor={dots.column < 2 ? 'start' : 'end'}
                data-own
              >
                {at(dots.column)}
              </text>
            </>
          )}
        </svg>
      ))}
    </figure>
  );
}
