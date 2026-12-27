import { describe, expect, it } from 'vitest';
import type { Seat } from '@/api/types';
import { longDay, shortDay, time } from './dates';
import { nameSize, saleState } from './show';
import { count, duration, money, ordinal, places, placesInside, shortId } from './words';

const seat = (row: string, number: number, section = 'stalls'): Seat => ({
  id: row + String(number),
  section,
  row,
  number,
  category: 'Stalls',
  x: 0,
  y: 0,
  angle: 0,
});

describe('money', () => {
  it('has cents only if there are some', () => {
    expect(money(21_600, 'EUR')).toBe('€216');
    expect(money(9_650, 'EUR')).toBe('€96.50');
    expect(money(9_605, 'EUR')).toBe('€96.05');
    expect(money(0, 'EUR')).toBe('€0');
    expect(money(123_456_700, 'EUR')).toBe('€1,234,567');
  });

  it('knows currencies without cents, and with more of them', () => {
    expect(money(5_000, 'JPY')).toBe('JP¥5,000');
    expect(money(12_500, 'KWD').replace(/\s/g, ' ')).toBe('KWD 12.500');
  });
});

describe('numbers in words', () => {
  it('counts', () => {
    expect(count(1, 'seat')).toBe('1 seat');
    expect(count(3, 'seat')).toBe('3 seats');
    expect(count(1_200, 'person', 'people')).toBe('1,200 people');
  });

  it('names places in a line', () => {
    expect([1, 2, 3, 4, 11, 12, 13, 21, 111, 112, 412, 1_002].map(ordinal)).toEqual([
      '1st',
      '2nd',
      '3rd',
      '4th',
      '11th',
      '12th',
      '13th',
      '21st',
      '111th',
      '112th',
      '412th',
      '1,002nd',
    ]);
  });

  it('says how long', () => {
    expect(duration(480)).toBe('8 minutes');
    expect(duration(60)).toBe('1 minute');
    expect(duration(90)).toBe('90 seconds');
    expect(duration(150)).toBe('2 minutes 30 seconds');
  });
});

describe('seats in words', () => {
  it('puts a row together', () => {
    expect(places([seat('G', 12), seat('G', 13), seat('G', 14)])).toBe('Row G, seats 12, 13, 14');
    expect(places([seat('G', 12), seat('H', 1)])).toBe('Row G, seat 12; Row H, seat 1');
    expect(placesInside([seat('G', 15), seat('H', 1)])).toBe('row G, seat 15; row H, seat 1');
  });

  it('keeps rows of different parts of the hall apart', () => {
    expect(places([seat('A', 1, 'front'), seat('A', 1, 'rear')])).toBe('Row A, seat 1; Row A, seat 1');
  });

  it('shortens numbers of tickets', () => {
    expect(shortId('01a2b5cf-3951-7f00-9347-8658a0c437f4')).toBe('A0C4 37F4');
  });
});

describe('dates', () => {
  it('are those of the hall', () => {
    expect(longDay('2027-03-13T23:30:00Z', 'Europe/Berlin')).toBe('Sunday 14 March 2027');
    expect(shortDay('2027-03-13T19:00:00Z', 'Europe/Berlin')).toBe('Sat 13 March 2027');
    expect(time('2027-03-13T19:00:00Z', 'Europe/Berlin')).toBe('20:00');
    expect(time('2027-03-12T23:05:00Z', 'Europe/Berlin')).toBe('00:05');
  });

  it('say whether tickets are on sale', () => {
    const sale = { saleOpensAt: '2027-01-08T09:00:00Z', saleClosesAt: '2027-03-13T18:00:00Z' };
    const at = (iso: string) => saleState(sale, Date.parse(iso));
    expect(at('2027-01-08T08:59:59Z')).toBe('NOT_YET_OPEN');
    expect(at('2027-01-08T09:00:00Z')).toBe('OPEN');
    expect(at('2027-03-13T18:00:00Z')).toBe('CLOSED');
  });
});

describe('names of shows', () => {
  it('get smaller type when they are long', () => {
    expect(nameSize('Tevren')).toBe('full');
    expect(nameSize('Tevren, the second of three nights')).toBe('long');
    expect(nameSize('Donaudampfschifffahrtsgesellschaft')).toBe('longest');
    expect(nameSize('An evening with a name that somebody thought about for much too long, twice')).toBe(
      'longest',
    );
  });
});
