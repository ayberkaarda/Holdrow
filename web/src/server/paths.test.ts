import { describe, expect, it } from 'vitest';
import { clientAddress, PEER } from './address';
import { readBody } from './body';
import { isSameOrigin } from './origin';
import { route } from './paths';
import { nameIn } from './token';

const ID = '01a2b5cf-3951-7f00-9347-8658a0c437f4';
const to = (method: string, path: string, query = '') =>
  route(method, path.split('/'), new URLSearchParams(query));

describe('what a browser can reach', () => {
  it('is what the shop needs', () => {
    expect(to('POST', `events/${ID}/holds`)).toEqual({
      path: `/v1/events/${ID}/holds`,
      isPersonal: true,
      hasBody: true,
    });
    expect(to('GET', `events/${ID}/availability`)).toEqual({
      path: `/v1/events/${ID}/availability`,
      isPersonal: false,
      hasBody: false,
    });
    expect(to('DELETE', `events/${ID}/line/mine`)?.path).toBe(`/v1/events/${ID}/line/mine`);
    expect(to('POST', `purchases/${ID}/cancel`)?.path).toBe(`/v1/purchases/${ID}/cancel`);
  });

  it('is nothing else', () => {
    for (const [method, path] of [
      ['POST', 'events'],
      ['POST', 'venues'],
      ['POST', 'payment-callbacks'],
      ['PUT', `holds/${ID}`],
      ['DELETE', `purchases/${ID}`],
      ['GET', `events/${ID}/holds`],
      ['GET', ''],
      ['GET', 'actuator/health'],
    ] as const) {
      expect(to(method, path)).toBeNull();
    }
  });

  it('cannot be talked into another path', () => {
    for (const path of [
      `events/../${ID}`,
      `events/${ID}/../../purchases`,
      `events/${ID}%2F..`,
      `events/{id}`,
      `events/${ID}?x=/availability`,
      `events/${ID.toUpperCase()}`,
      `events//${ID}`,
      `http://example.com`,
      `.`,
    ]) {
      expect(to('GET', path)).toBeNull();
    }
  });

  it('passes on a limit and no other question', () => {
    expect(to('GET', 'purchases', 'limit=100&sort=x')?.path).toBe('/v1/purchases?limit=100');
    expect(to('GET', 'purchases', 'limit=1%26a=b')?.path).toBe('/v1/purchases');
    expect(to('GET', `purchases/${ID}`, 'limit=5')?.path).toBe(`/v1/purchases/${ID}`);
  });
});

describe('where a request comes from', () => {
  const from = (headers: Record<string, string>) => isSameOrigin(new Headers(headers));

  it('is what the browser says', () => {
    expect(from({ 'sec-fetch-site': 'same-origin' })).toBe(true);
    for (const site of ['same-site', 'cross-site', 'none', '']) {
      expect(from({ 'sec-fetch-site': site, origin: 'http://shop', host: 'shop' })).toBe(false);
    }
  });

  it('is the origin for older browsers', () => {
    expect(from({ origin: 'https://shop.example', host: 'shop.example' })).toBe(true);
    expect(from({ origin: 'http://localhost:3000', host: 'localhost:3000' })).toBe(true);
    expect(from({ origin: 'https://evil.example', host: 'shop.example' })).toBe(false);
    expect(from({ origin: 'http://localhost:4000', host: 'localhost:3000' })).toBe(false);
    expect(from({ origin: 'null', host: 'shop.example' })).toBe(false);
    expect(from({ host: 'shop.example' })).toBe(false);
  });
});

describe('the address that is counted', () => {
  const address = (peer: string, forwarded: string | null, proxies = 0) =>
    clientAddress(
      new Headers({ [PEER]: peer, ...(forwarded !== null && { 'x-forwarded-for': forwarded }) }),
      proxies,
    );

  it('is that of the connection, whatever a browser claims', () => {
    expect(address('203.0.113.7', null)).toBe('203.0.113.7');
    expect(address('203.0.113.7', '1.2.3.4')).toBe('203.0.113.7');
    expect(address('::ffff:203.0.113.7', '1.2.3.4, 5.6.7.8')).toBe('203.0.113.7');
    expect(address('2001:db8::1', null)).toBe('2001:db8::1');
  });

  it('is what our own proxies saw, counted from the right', () => {
    expect(address('10.0.0.2', '203.0.113.7', 1)).toBe('203.0.113.7');
    expect(address('10.0.0.2', '1.2.3.4, 203.0.113.7', 1)).toBe('203.0.113.7');
    expect(address('10.0.0.2', '1.2.3.4, 203.0.113.7, 10.0.0.3', 2)).toBe('203.0.113.7');
    expect(address('10.0.0.2', null, 1)).toBe('10.0.0.2');
  });

  it('is an address or nothing', () => {
    expect(address('', null)).toBeNull();
    expect(address('10.0.0.2', 'unknown', 1)).toBeNull();
  });
});

describe('a session', () => {
  const token = (claims: object) => `x.${Buffer.from(JSON.stringify(claims)).toString('base64url')}.y`;

  it('has the name of the customer until it is over', () => {
    expect(nameIn(token({ sub: 'Şükran', exp: 100 }), 99_000)).toBe('Şükran');
    expect(nameIn(token({ sub: 'Ada', exp: 100 }), 100_000)).toBeNull();
    expect(nameIn(token({ sub: 'Ada' }), 0)).toBeNull();
    expect(nameIn('nonsense', 0)).toBeNull();
  });
});

describe('a body', () => {
  const sent = (body: string) => new Request('http://shop', { method: 'POST', body });

  it('is only read up to a limit', async () => {
    expect(await readBody(sent('{"seats":["G12"]}'), 100)).toBe('{"seats":["G12"]}');
    expect(await readBody(sent('x'.repeat(101)), 100)).toBeNull();
    expect(await readBody(new Request('http://shop'), 100)).toBe('');
  });
});
