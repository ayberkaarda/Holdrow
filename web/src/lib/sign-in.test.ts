import { describe, expect, it } from 'vitest';
import { cleanName, localPath, signInAddress } from './sign-in';

describe('where signing in leads', () => {
  it('stays in the shop', () => {
    expect(localPath('/events/1/seats?a=b')).toBe('/events/1/seats?a=b');
    for (const elsewhere of [
      null,
      '',
      'https://example.com',
      '//example.com',
      '/\\example.com',
      '/\t/example.com',
      '/a/..//example.com',
      'javascript:alert(1)',
      '/api/session/end',
    ]) {
      expect(localPath(elsewhere)).toBe('/');
    }
  });

  it('is part of the address', () => {
    expect(signInAddress('/tickets')).toBe('/sign-in?next=%2Ftickets');
    expect(signInAddress('/tickets', 'again')).toBe('/sign-in?next=%2Ftickets&note=again');
  });
});

describe('a name', () => {
  it('is an account, so it has one form', () => {
    expect(cleanName('  Ada   Lovelace ')).toBe('Ada Lovelace');
    expect(cleanName('Şu\u0308kran\u0000')).toBe('Şükran');
  });

  it('must be there and not too long', () => {
    expect(cleanName(null)).toBeNull();
    expect(cleanName(' \n\u200b')).toBeNull();
    expect(cleanName('x'.repeat(61))).toBeNull();
  });
});
