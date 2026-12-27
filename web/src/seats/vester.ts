import type { Seat } from '@/api/types';

/** The hall of the sample data, for tests: 500 seats in 17 rows. */
const ROWS = [
  ['front', 'A', 150, [5, 12, 5]],
  ['front', 'B', 180, [6, 12, 6]],
  ['front', 'C', 210, [6, 12, 6]],
  ['front', 'D', 240, [7, 12, 7]],
  ...'EFGHJKLM'.split('').map((row, i) => ['stalls', row, 312 + i * 30, [9, 12, 9]] as const),
  ...'NPQ'.split('').map((row, i) => ['rear', row, 606 + i * 30, [12, 12, 12]] as const),
] as const;

const PITCH = 26;
const AISLE = 34;
const DEPTH = 1_000;
const CATEGORY = { front: 'Front stalls', stalls: 'Stalls', rear: 'Rear balcony', side: 'Side balcony' };

export function vesterHall(): Seat[] {
  const seats: Seat[] = [];
  const add = (
    section: keyof typeof CATEGORY,
    row: string,
    number: number,
    x: number,
    y: number,
    angle: number,
  ) => {
    seats.push({ id: `${row}${number}`, section, row, number, category: CATEGORY[section], x, y, angle });
  };
  for (const [section, row, y, blocks] of ROWS) {
    const r = y + DEPTH;
    let along = -(blocks.reduce((a: number, b: number) => a + b, 0) * PITCH + 2 * AISLE) / 2;
    let number = 0;
    for (const block of blocks) {
      for (let i = 0; i < block; i++) {
        const angle = (along + PITCH / 2) / r;
        add(section, row, ++number, r * Math.sin(angle), r * Math.cos(angle) - DEPTH, -angle);
        along += PITCH;
      }
      along += AISLE;
    }
  }
  for (const [row, x] of [
    ['S', 468],
    ['T', 498],
  ] as const) {
    for (let i = 0; i < 28; i++) {
      const side = i < 14 ? -1 : 1;
      add('side', row, i + 1, side * x, 99 + (i % 14) * PITCH, (side * Math.PI) / 2);
    }
  }
  return seats;
}
