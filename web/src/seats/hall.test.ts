import { describe, expect, it } from 'vitest';
import type { Seat } from '@/api/types';
import { bounded, NEAR } from './camera';
import { busiest, chainPath, hallOf, seatAfterKey } from './hall';
import { vesterHall } from './vester';

const map = vesterHall();
const hall = hallOf(map);
const seat = (id: string) => hall.byId.get(id) as Seat;

describe('the hall', () => {
  it('has the size and the stage of the design', () => {
    expect(map).toHaveLength(500);
    const { x, y, width, height } = hall.box;
    expect([x, y, width, height].map(Math.round)).toEqual([-545, -14, 1090, 712]);
    expect(hall.stage.path.replace(/-?[\d.]+/g, (n) => Math.round(Number(n)).toString())).toBe(
      'M-226 2L226 2L262 62Q0 82 -262 62Z',
    );
  });

  it('has names over its five parts and letters in the aisles', () => {
    expect(hall.areas.map((area) => [area.category, area.isAlongWall, Math.round(area.x) + 0])).toEqual(
      expect.arrayContaining([
        ['Front stalls', false, 0],
        ['Stalls', false, 0],
        ['Rear balcony', false, 0],
        ['Side balcony', true, -483],
        ['Side balcony', true, 483],
      ]),
    );
    expect(hall.areas).toHaveLength(5);
    expect(hall.letters).toHaveLength(30);
  });

  it('is drawn the same in other units and at another place', () => {
    const moved = hallOf(map.map((s) => ({ ...s, x: s.x * 2 + 5_000, y: s.y * 2 - 700 })));
    expect(moved.box.width).toBeCloseTo(hall.box.width, 0);
    expect(moved.box.height).toBeCloseTo(hall.box.height, 0);
    expect(moved.areas).toHaveLength(5);
  });

  it('survives halls that are not like ours', () => {
    expect(hallOf([]).seats).toEqual([]);
    const one = hallOf([seat('G12')]);
    expect(one.areas).toHaveLength(1);
    expect(Object.values(one.box).every(Number.isFinite)).toBe(true);
  });

  it('joins seats that are next to each other', () => {
    const parts = (ids: string[]) => chainPath(ids.map(seat)).match(/M/g)?.length;
    expect(parts(['G12', 'G13', 'G14'])).toBe(1);
    expect(parts(['G12', 'G14'])).toBe(2);
    // An aisle is between them.
    expect(parts(['G9', 'G10'])).toBe(2);
    expect(parts(['G12', 'H12'])).toBe(2);
  });

  it('finds the part with the most seats left', () => {
    const free = ['G1', 'G20', 'G21', 'H20', 'H21'].map(seat);
    expect(['G20', 'G21', 'H20', 'H21']).toContain(busiest(free)?.id);
    expect(busiest([])).toBeUndefined();
  });
});

describe('the arrow keys', () => {
  const free = hall.seats.filter((s) => !['G13', 'G14', 'H12'].includes(s.id));
  const after = (key: string, from: string) => seatAfterKey(key, seat(from), free)?.id;

  it('skip seats that are taken', () => {
    expect(after('ArrowRight', 'G12')).toBe('G15');
    expect(after('ArrowLeft', 'G15')).toBe('G12');
  });

  it('cross aisles, rows and parts of the hall', () => {
    expect(after('ArrowRight', 'G9')).toBe('G10');
    expect(after('ArrowUp', 'G12')).toBe('F12');
    expect(after('ArrowDown', 'M12')).toMatch(/^N1[3-7]$/);
    expect(after('ArrowDown', 'S3')).toBe('S4');
  });

  it('lead to the ends of a row and stop there', () => {
    expect(after('Home', 'G12')).toBe('G1');
    expect(after('End', 'G12')).toBe('G30');
    expect(after('ArrowUp', 'A12')).toBeUndefined();
    expect(after('Enter', 'G12')).toBeUndefined();
  });

  const reached = (among: readonly Seat[]) => {
    const seen = new Set(among.slice(0, 1));
    for (const from of seen) {
      for (const key of ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End']) {
        const next = seatAfterKey(key, from, among);
        if (next) {
          seen.add(next);
        }
      }
    }
    return seen.size;
  };

  it('reach every seat', () => {
    expect(reached(hall.seats)).toBe(500);
  });

  it('reach every seat when few are left', () => {
    for (const step of [3, 7, 11, 17, 29, 61, 113]) {
      const left = hall.seats.filter((_, i) => (i * i + i) % step === 0 || i % (step * 2) === 1);
      expect(reached(left)).toBe(left.length);
    }
  });
});

describe('the near map', () => {
  it('cannot be pushed away from the seats', () => {
    const at = (x: number, y: number) => bounded([x, y, NEAR], hall.box, 390, 500);
    const [left, top] = at(10_000, 10_000);
    const [right, bottom] = at(-10_000, -10_000);
    expect(left).toBeGreaterThan(right);
    expect(top).toBeGreaterThan(bottom);
    expect(at(left, top)).toEqual([left, top, NEAR]);
  });
});
