import type { Seat } from '@/api/types';

/** The hall as it is drawn. All lengths are in units in which neighbouring seats are 26 apart. */
export interface Hall {
  /** Row after row, each from the first number to the last. */
  seats: Seat[];
  byId: ReadonlyMap<string, Seat>;
  box: Box;
  stage: Stage;
  /** The floor under the seats. */
  floor: string;
  areas: Area[];
  /** Names of rows, in the aisles. */
  letters: Label[];
}

export interface Box {
  x: number;
  y: number;
  width: number;
  height: number;
}

interface Stage {
  path: string;
  x: number;
  y: number;
}

/** Seats of one kind that are close together. A kind can have several, like the two side balconies. */
export interface Area {
  category: string;
  /** Whether its rows run along a wall. Then there is less room for its name. */
  isAlongWall: boolean;
  x: number;
  y: number;
}

export interface Label {
  text: string;
  x: number;
  y: number;
}

export const PITCH = 26;
/** How far the floor reaches beyond the middle of the outer seats. */
const EDGE = 11;
/** Wider than an aisle, narrower than the way to another part of the hall. */
const APART = 70;

type Point = Pick<Seat, 'x' | 'y' | 'angle'>;

export const round = (n: number) => Math.round(n * 10) / 10;

export function hallOf(map: readonly Seat[]): Hall {
  const rows = rowsOf(map);
  const scale = PITCH / pitchOf(rows);
  const scaled = rows.map((row) =>
    row.map((seat) => (scale === 1 ? seat : { ...seat, x: seat.x * scale, y: seat.y * scale })),
  );
  const seats = scaled.flat();
  const clusters = clustersOf(seats);
  const facing = clusters.filter((cluster) => !isAlongWall(cluster));
  const front = [...facing].sort((a, b) => a.label.y - b.label.y)[0];
  const left = Math.min(...seats.map((seat) => seat.x));
  const right = Math.max(...seats.map((seat) => seat.x));
  const top = Math.min(...seats.map((seat) => seat.y));
  const bottom = Math.max(...seats.map((seat) => seat.y));
  const stage = stageAt(front ? front.label.x : (left + right) / 2, front ? front.label.y - 118 : top - 99);
  const y = Math.min(top - 113, stage.y - 56);
  return {
    seats,
    byId: new Map(seats.map((seat) => [seat.id, seat])),
    box: { x: left - 47, y, width: right - left + 94, height: bottom + 32 - y },
    stage,
    floor: clusters.map((cluster) => cluster.floor).join(''),
    areas: clusters.map((cluster) => ({
      category: cluster.seats[0]?.category ?? '',
      isAlongWall: isAlongWall(cluster),
      ...cluster.label,
    })),
    letters: scaled.flatMap(lettersOf),
  };
}

function rowsOf(map: readonly Seat[]): Seat[][] {
  const rows = new Map<string, Seat[]>();
  for (const seat of map) {
    const key = `${seat.section}\n${seat.row}`;
    const row = rows.get(key);
    if (row) {
      row.push(seat);
    } else {
      rows.set(key, [seat]);
    }
  }
  const sorted = [...rows.values()];
  sorted.forEach((row) => row.sort((a, b) => a.number - b.number));
  return sorted;
}

/** The usual distance between neighbours. */
function pitchOf(rows: readonly Seat[][]): number {
  const distances = rows
    .flatMap((row) => row.slice(1).map((seat, i) => distance(seat, row[i] ?? seat)))
    .filter((d) => d > 0)
    .sort((a, b) => a - b);
  return distances[Math.floor(distances.length / 2)] ?? PITCH;
}

export function distance(a: Point, b: Point): number {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

interface Cluster {
  seats: Seat[];
  angle: number;
  floor: string;
  label: { x: number; y: number };
}

function isAlongWall({ angle }: Cluster): boolean {
  return Math.abs(angle) > Math.PI / 4;
}

function clustersOf(seats: readonly Seat[]): Cluster[] {
  const left = new Map<string, Seat[]>();
  const cell = (seat: Seat, dx = 0, dy = 0) =>
    `${seat.section}\n${Math.floor(seat.x / APART) + dx}\n${Math.floor(seat.y / APART) + dy}`;
  for (const seat of seats) {
    left.set(cell(seat), [...(left.get(cell(seat)) ?? []), seat]);
  }
  const seen = new Set<Seat>();
  const clusters: Cluster[] = [];
  for (const first of seats) {
    if (seen.has(first)) {
      continue;
    }
    seen.add(first);
    const found = [first];
    for (const seat of found) {
      for (const dx of [-1, 0, 1]) {
        for (const dy of [-1, 0, 1]) {
          for (const other of left.get(cell(seat, dx, dy)) ?? []) {
            if (!seen.has(other) && distance(seat, other) < APART) {
              seen.add(other);
              found.push(other);
            }
          }
        }
      }
    }
    clusters.push(clusterOf(found));
  }
  return clusters;
}

function clusterOf(seats: Seat[]): Cluster {
  const angle = mean(seats.map((seat) => seat.angle));
  // From the front of a seat to its back, and from its left to its right.
  const back = (p: Point) => p.y * Math.cos(angle) - p.x * Math.sin(angle);
  const across = (p: Point) => p.x * Math.cos(angle) + p.y * Math.sin(angle);
  const rows = rowsOf(seats)
    .map((row) => row.sort((a, b) => across(a) - across(b)))
    .sort((a, b) => mean(a.map(back)) - mean(b.map(back)));
  const first = rows[0] ?? [];
  const last = rows.at(-1) ?? first;
  const floor = [...edge(first, -EDGE), ...edge(last, EDGE).reverse()];
  const x = mean(seats.map((seat) => seat.x));
  const middle = first.reduce((best, seat) => (Math.abs(seat.x - x) < Math.abs(best.x - x) ? seat : best));
  const cluster = { seats, angle, floor: `M${floor.join('L')}Z` };
  return Math.abs(angle) > Math.PI / 4
    ? { ...cluster, label: { x: round(x), y: round(Math.min(...seats.map((seat) => seat.y)) - 31) } }
    : { ...cluster, label: { x: round(x), y: round(middle.y - 32) } };
}

/** A line along a row, in front of it or behind it, a little longer than the row. */
function edge(row: readonly Seat[], depth: number): string[] {
  const start = row[0];
  const end = row.at(-1);
  return start && end
    ? [at(start, -EDGE, depth), ...row.map((seat) => at(seat, 0, depth)), at(end, EDGE, depth)]
    : [];
}

function mean(numbers: readonly number[]): number {
  return numbers.reduce((sum, n) => sum + n, 0) / Math.max(numbers.length, 1);
}

/** The API does not say where the stage is. Rows are numbered away from it, so it is in front of the first ones. */
function stageAt(x: number, y: number): Stage {
  const p = (dx: number, dy: number) => `${round(x + dx)} ${round(y + dy)}`;
  return {
    path: `M${p(-226, 2)}L${p(226, 2)}L${p(262, 62)}Q${p(0, 82)} ${p(-262, 62)}Z`,
    x: round(x),
    y: round(y + 42),
  };
}

function lettersOf(row: readonly Seat[]): Label[] {
  return row.slice(1).flatMap((seat, i) => {
    const before = row[i] ?? seat;
    const gap = distance(before, seat);
    return gap > PITCH * 1.5 && gap < APART
      ? [{ text: seat.row, x: round((seat.x + before.x) / 2), y: round((seat.y + before.y) / 2 + 4.5) }]
      : [];
  });
}

/** A point given from the middle of a seat, looking from its back to its front. */
function at(seat: Point, x: number, y: number): string {
  const c = Math.cos(seat.angle);
  const s = Math.sin(seat.angle);
  return `${round(seat.x + x * c - y * s)} ${round(seat.y + x * s + y * c)}`;
}

/** Flat at the front, round at the back. */
export function seatPath(seat: Point, width: number, height: number, front: number, back: number): string {
  const a = width / 2;
  const b = height / 2;
  const to = (r: number, x: number, y: number) => `A${r} ${r} 0 0 1 ${at(seat, x, y)}`;
  return (
    `M${at(seat, -a + front, -b)}L${at(seat, a - front, -b)}${to(front, a, -b + front)}` +
    `L${at(seat, a, b - back)}${to(back, a - back, b)}L${at(seat, -a + back, b)}${to(back, -a, b - back)}` +
    `L${at(seat, -a, -b + front)}${to(front, -a + front, -b)}Z`
  );
}

export function dotPath(seat: Point, r: number): string {
  return `M${round(seat.x - r)} ${round(seat.y)}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0Z`;
}

/** One line through seats that are next to each other. A gap begins a new one. */
export function chainPath(seats: readonly Seat[]): string {
  return seats
    .map((seat, i) => {
      const before = seats[i - 1];
      const isNext = before && before.row === seat.row && distance(before, seat) < PITCH * 1.2;
      return `${isNext ? 'L' : 'M'}${round(seat.x)} ${round(seat.y)}${isNext ? '' : 'l0 0.01'}`;
    })
    .join('');
}

/** The seat around which the most others are. That is where to look first. */
export function busiest(seats: readonly Seat[]): Seat | undefined {
  let best: Seat | undefined;
  let most = -1;
  for (const seat of seats) {
    const near = seats.filter(
      (other) => Math.abs(other.x - seat.x) < 100 && Math.abs(other.y - seat.y) < 90,
    ).length;
    if (near > most) {
      most = near;
      best = seat;
    }
  }
  return best;
}

const WAYS: Partial<Record<string, [number, number]>> = {
  ArrowLeft: [-1, 0],
  ArrowRight: [1, 0],
  ArrowUp: [0, -1],
  ArrowDown: [0, 1],
};

/** Where a key leads from a seat, among the seats that can be chosen. */
export function seatAfterKey(key: string, from: Seat, seats: readonly Seat[]): Seat | undefined {
  if (key === 'Home' || key === 'End') {
    const row = seats.filter((seat) => seat.section === from.section && seat.row === from.row);
    return key === 'Home' ? row[0] : row.at(-1);
  }
  const way = WAYS[key];
  if (!way) {
    return undefined;
  }
  let best: Seat | undefined;
  let least = Infinity;
  for (const seat of seats) {
    const dx = seat.x - from.x;
    const dy = seat.y - from.y;
    const along = dx * way[0] + dy * way[1];
    const across = Math.abs(dx * way[1]) + Math.abs(dy * way[0]);
    // Rows are bent, so far to the side even the row behind lies a little further up.
    if (along <= PITCH / 4 || (way[1] !== 0 && across > along * 3)) {
      continue;
    }
    const isSameRow = seat.section === from.section && seat.row === from.row;
    // Going sideways stays in the row as long as there is a seat left in it.
    const cost = along + across * 3 + (way[0] !== 0 && !isSameRow ? 1_000 : 0);
    if (cost < least) {
      least = cost;
      best = seat;
    }
  }
  return best;
}
