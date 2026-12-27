/** The line as dots: a column for each group that goes in together, four dots wide and ten high. */
export interface Dots {
  /** How many minutes each column stands for. */
  minutes: number;
  /** How many people each dot stands for. */
  people: number;
  /** The column of the customer, from 0. */
  column: number;
  /** The dot of the customer in it, from 0. */
  dot: number;
}

export const COLUMNS = 11;
export const DOTS = 40;
const ACROSS = 4;

/** Steps in which people think about time. */
const STEPS = [1, 2, 3, 5, 10, 15, 20, 30, 60, 120, 180, 240, 360, 720, 1_440];

/** The whole line up to the customer always fits. If it is long, or slow, a column stands for more than a minute. */
export function dotsFor(position: number, perMinute: number): Dots {
  const needed = Math.max(position / (perMinute * COLUMNS), Math.min(DOTS / perMinute, 60));
  const last = STEPS.at(-1) ?? 1;
  const minutes = STEPS.find((step) => step >= needed) ?? Math.ceil(needed / last) * last;
  const inColumn = minutes * perMinute;
  const ahead = position - 1;
  return {
    minutes,
    people: inColumn / DOTS,
    column: Math.floor(ahead / inColumn),
    dot: Math.min(DOTS - 1, Math.floor(((ahead % inColumn) / inColumn) * DOTS)),
  };
}

export interface Drawing {
  width: number;
  height: number;
  /** From one column to the next, and from one dot to the next. */
  column: number;
  pitch: number;
  start: number;
  radius: number;
  own: number;
  ring: number;
}

const disc = (x: number, y: number, r: number) =>
  `M${(x - r).toFixed(1)} ${y.toFixed(1)}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0Z`;

export function drawn({ column, dot }: Dots, size: Drawing) {
  const spot = (i: number): [number, number] => {
    const k = i % DOTS;
    return [
      size.start + Math.floor(i / DOTS) * size.column + (k % ACROSS) * size.pitch,
      size.start + Math.floor(k / ACROSS) * size.pitch,
    ];
  };
  const run = (from: number, to: number) =>
    Array.from({ length: Math.max(0, to - from) }, (_, i) => disc(...spot(from + i), size.radius)).join('');
  const own = column * DOTS + dot;
  return {
    ahead: run(0, own),
    behind: run(own + 1, COLUMNS * DOTS),
    own: disc(...spot(own), size.own),
    ring: disc(...spot(own), size.ring),
    /** The middle of each column. */
    middles: Array.from({ length: COLUMNS }, (_, i) => size.start + 1.5 * size.pitch + i * size.column),
  };
}
