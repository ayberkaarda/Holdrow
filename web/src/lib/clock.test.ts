import { describe, expect, it } from 'vitest';
import { clockFace, secondsUntil, ServerClock } from './clock';

const NOON = Date.parse('2027-01-01T12:00:00Z');
const iso = (ms: number) => new Date(ms).toISOString();

/** A computer whose own counter began at 0. */
function setUp() {
  let ticks = 0;
  const clock = new ServerClock(() => ticks);
  const wait = (ms: number) => {
    ticks += ms;
  };
  /** An answer that took this long, half on the way there and half back. */
  const hear = (roundTrip: number, server: number, split = 0.5) => {
    const tell = clock.ask();
    wait(roundTrip * split);
    const time = iso(server);
    wait(roundTrip * (1 - split));
    tell(time);
  };
  return { clock, wait, hear, ticks: () => ticks };
}

describe('the clock of the service', () => {
  it('knows nothing before the first answer', () => {
    expect(setUp().clock.now()).toBeNull();
  });

  it('assumes that the answer was made halfway', () => {
    const { clock, hear, wait } = setUp();
    hear(200, NOON);
    expect(clock.now()).toBe(NOON + 100);
    wait(5_000);
    expect(clock.now()).toBe(NOON + 5_100);
  });

  it('is never wrong by more than half of the way', () => {
    const { clock, hear } = setUp();
    hear(200, NOON, 0);
    expect(Math.abs((clock.now() ?? 0) - (NOON + 200))).toBeLessThanOrEqual(100);
  });

  it('keeps a quick answer when a slow one comes', () => {
    const { clock, hear } = setUp();
    hear(20, NOON);
    // Took two seconds, nearly all of it on the way back.
    hear(2_000, NOON + 10 + 100, 0.05);
    expect(clock.now()).toBe(NOON + 10 + 2_000);
  });

  it('prefers a quicker answer', () => {
    const { clock, hear } = setUp();
    hear(2_000, NOON, 0);
    hear(10, NOON + 2_005);
    expect(clock.now()).toBe(NOON + 2_010);
  });

  it('believes a new answer after the computer has slept', () => {
    const { clock, hear } = setUp();
    hear(10, NOON);
    // An hour went by without a tick.
    hear(400, NOON + 3_600_000);
    expect(clock.now()).toBe(NOON + 3_600_000 + 200);
  });

  it('takes slower answers again when the best one is old', () => {
    const { clock, hear, wait } = setUp();
    hear(20, NOON);
    wait(10 * 60_000);
    hear(100, NOON + 10 * 60_000 + 60);
    expect(clock.now()).toBe(NOON + 10 * 60_000 + 110);
  });

  it('ignores what is not a time', () => {
    const { clock, hear } = setUp();
    hear(20, NOON);
    clock.ask()('soon');
    expect(clock.now()).toBe(NOON + 10);
  });
});

describe('a countdown', () => {
  it('shows a second until it is over', () => {
    const end = iso(NOON);
    expect(secondsUntil(end, NOON - 1_000)).toBe(1);
    expect(secondsUntil(end, NOON - 1)).toBe(1);
    expect(secondsUntil(end, NOON)).toBe(0);
    expect(secondsUntil(end, NOON + 5_000)).toBe(0);
  });

  it('looks like a clock', () => {
    expect(clockFace(462)).toBe('07:42');
    expect(clockFace(0)).toBe('00:00');
    expect(clockFace(3_600)).toBe('60:00');
  });
});
