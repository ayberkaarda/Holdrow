import { describe, expect, it } from 'vitest';
import type { Availability, Hold } from '@/api/types';
import { hallOf } from './hall';
import { firstOrder, hasVanished, nextOrder, type Order, type Step } from './order';
import { vesterHall } from './vester';

const { byId } = hallOf(vesterHall());
const seats = (held: string[] = [], sold: string[] = []): Availability => ({
  asOf: '2027-01-01T12:00:00Z',
  held,
  sold,
});
const hold = (...ids: string[]): Hold => ({
  id: 'h',
  eventId: 'e',
  state: 'ACTIVE',
  seats: ids.map((id) => ({ id, category: 'Stalls', amountMinor: 7_200 })),
  totalMinor: 7_200 * ids.length,
  currency: 'EUR',
  expiresAt: '2027-01-01T12:08:00Z',
  now: '2027-01-01T12:00:00Z',
});
const after = (order: Order, ...steps: Step[]) =>
  steps.reduce((before, step) => nextOrder(byId, before, step), order);
const pick = (...ids: string[]): Step[] => ids.map((seat) => ({ type: 'toggle', seat, limit: 4 }));
const start = firstOrder(seats(['F1'], ['A1']), null);

describe('choosing seats', () => {
  it('keeps the order of the hall', () => {
    expect(after(start, ...pick('G14', 'G2', 'G13')).picks).toEqual(['G2', 'G13', 'G14']);
  });

  it('takes a seat out again', () => {
    expect(after(start, ...pick('G12', 'G13', 'G12')).picks).toEqual(['G13']);
  });

  it('stops at the limit and says so', () => {
    const full = after(start, ...pick('G1', 'G2', 'G3', 'G4', 'G5'));
    expect(full.picks).toEqual(['G1', 'G2', 'G3', 'G4']);
    expect(full.note).toEqual({ kind: 'limit' });
    expect(after(full, ...pick('G4')).note).toBeNull();
  });

  it('leaves taken and unknown seats alone', () => {
    expect(after(start, ...pick('F1', 'A1', 'Z9')).picks).toEqual([]);
  });

  it('loses a seat that somebody else took meanwhile', () => {
    const order = after(start, ...pick('G12', 'G13'), { type: 'look', seats: seats([], ['G13']) });
    expect(order.picks).toEqual(['G12']);
    expect(order.note).toEqual({ kind: 'gone', lost: ['G13'] });
  });

  it('remembers seats after a reload, if they are still free', () => {
    const order = after(start, { type: 'restore', seats: ['F1', 'G2', 'G1', 'G3'], limit: 2 });
    expect(order.picks).toEqual(['G1', 'G2']);
    expect(after(order, { type: 'restore', seats: ['H1'], limit: 4 }).picks).toEqual(['G1', 'G2']);
  });
});

describe('holding seats', () => {
  const chosen = after(start, ...pick('G12', 'G13', 'G14', 'G15'));

  it('gives all or none', () => {
    const refused = after(chosen, { type: 'refused', lost: ['G15'] });
    expect(refused.hold).toBeNull();
    expect(refused.picks).toEqual(['G12', 'G13', 'G14']);
    expect(refused.held.has('G15')).toBe(true);
    // Looking again does not take the message away.
    expect(after(refused, { type: 'look', seats: seats(['G15']) }).note).toEqual({
      kind: 'refused',
      lost: ['G15'],
    });
  });

  it('ends choosing', () => {
    const held = after(chosen, { type: 'held', hold: hold('G12', 'G13') });
    expect(held.picks).toEqual([]);
    expect(after(held, ...pick('G1')).picks).toEqual([]);
    expect(after(held, { type: 'look', seats: seats(['G12', 'G13']) }).note).toBeNull();
  });

  it('puts the seats back when it is over', () => {
    const held = after(chosen, { type: 'held', hold: hold('G12') }, { type: 'look', seats: seats(['G12']) });
    const over = after(held, { type: 'ended', hold: 'h', how: 'expired' });
    expect(over.note).toEqual({ kind: 'expired', seats: ['G12'] });
    expect(after(over, ...pick('G12')).picks).toEqual(['G12']);
  });

  it('ends only once', () => {
    const held = after(chosen, { type: 'held', hold: hold('G12') });
    const over = after(held, { type: 'ended', hold: 'h', how: 'expired' }, ...pick('G2'));
    expect(after(over, { type: 'ended', hold: 'h', how: 'expired' })).toBe(over);
  });

  it('notices when another tab released the seats', () => {
    const later = { ...seats(['G12']), asOf: '2027-01-01T12:00:05Z' };
    expect(hasVanished(hold('G12'), later)).toBe(false);
    expect(hasVanished(hold('G12', 'G13'), later)).toBe(true);
    // An answer from before the hold knows nothing about it.
    expect(hasVanished(hold('G12'), { ...seats(), asOf: '2027-01-01T11:59:59Z' })).toBe(false);
  });
});
