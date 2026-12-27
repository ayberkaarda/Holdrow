import { describe, expect, it } from 'vitest';
import { COLUMNS, DOTS, dotsFor, drawn } from './dots';

describe('the line as dots', () => {
  it('is that of the design', () => {
    expect(dotsFor(412, 40)).toEqual({ minutes: 1, people: 1, column: 10, dot: 11 });
    expect(dotsFor(1, 40)).toEqual({ minutes: 1, people: 1, column: 0, dot: 0 });
  });

  it('always fits', () => {
    for (const perMinute of [1, 5, 15, 40, 250, 100_000]) {
      for (const position of [1, 2, 39, 40, 41, 440, 441, 5_000, 1_000_000]) {
        const dots = dotsFor(position, perMinute);
        expect(dots.column).toBeGreaterThanOrEqual(0);
        expect(dots.column).toBeLessThan(COLUMNS);
        expect(dots.dot).toBeLessThan(DOTS);
      }
    }
  });

  it('puts more people into a dot when the line is long', () => {
    expect(dotsFor(5_000, 40)).toMatchObject({ minutes: 15, people: 15, column: 8 });
    expect(dotsFor(900, 100)).toMatchObject({ minutes: 1, people: 2.5, column: 8 });
  });

  it('has everybody ahead, the customer, and places behind', () => {
    const size = { width: 0, height: 0, start: 9, column: 84.4, pitch: 16, radius: 5, own: 6, ring: 10 };
    const line = drawn(dotsFor(412, 40), size);
    const discs = (path: string) => path.match(/M/g)?.length ?? 0;
    expect([discs(line.ahead), discs(line.own), discs(line.behind)]).toEqual([411, 1, 28]);
  });
});
