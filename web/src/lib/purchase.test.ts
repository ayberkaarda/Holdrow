import { describe, expect, it } from 'vitest';
import type { Hold, Purchase } from '@/api/types';
import { isUnderWay, purchaseOf, stageOf, ticketsFor } from './purchase';

const hold = (state: Hold['state']): Hold => ({
  id: 'h',
  eventId: 'e',
  state,
  seats: [],
  totalMinor: 0,
  currency: 'EUR',
  expiresAt: '2027-01-01T12:00:00Z',
  now: '2027-01-01T11:55:00Z',
});
const purchase = (state: Purchase['state'], more: Partial<Purchase> = {}): Purchase => ({
  id: 'p',
  eventId: 'e',
  holdId: 'h',
  state,
  reason: null,
  totalMinor: 0,
  currency: 'EUR',
  payBy: '2027-01-01T12:00:00Z',
  createdAt: '2027-01-01T11:55:00Z',
  seats: [],
  tickets: [],
  ...more,
});

describe('the way from held seats to tickets', () => {
  it('follows from what the service knows', () => {
    expect(stageOf(hold('ACTIVE'), null, false)).toBe('choose');
    expect(stageOf(hold('PAYING'), purchase('PAYING'), false)).toBe('follow');
    expect(stageOf(hold('COMPLETED'), purchase('CONFIRMED'), true)).toBe('follow');
    expect(stageOf(hold('EXPIRED'), purchase('REFUNDING'), true)).toBe('follow');
    expect(stageOf(hold('EXPIRED'), null, true)).toBe('over');
    expect(stageOf(hold('RELEASED'), null, false)).toBe('over');
  });

  it('lets a customer try another card while the seats are held', () => {
    expect(stageOf(hold('ACTIVE'), purchase('FAILED'), false)).toBe('choose');
    expect(stageOf(hold('ACTIVE'), purchase('FAILED'), true)).toBe('over');
    expect(stageOf(hold('EXPIRED'), purchase('FAILED'), false)).toBe('over');
  });

  it('knows which states are final', () => {
    const states = ['PAYING', 'CANCELLING', 'REFUNDING', 'CONFIRMED', 'FAILED', 'REFUNDED'] as const;
    expect(states.filter((state) => isUnderWay({ state }))).toEqual(['PAYING', 'CANCELLING', 'REFUNDING']);
  });
});

describe('the purchases of a customer', () => {
  const ticket = { id: 't', seat: 'G12' };
  const list = [
    purchase('CONFIRMED', { id: 'new', tickets: [ticket, ticket] }),
    purchase('FAILED', { id: 'old' }),
    purchase('CONFIRMED', { id: 'other', eventId: 'f', holdId: 'g', tickets: [ticket] }),
  ];

  it('have the latest first', () => {
    expect(purchaseOf('h', list)?.id).toBe('new');
    expect(purchaseOf('x', list)).toBeNull();
  });

  it('count towards the limit of one event', () => {
    expect(ticketsFor('e', list)).toBe(2);
    expect(ticketsFor('x', list)).toBe(0);
  });
});
