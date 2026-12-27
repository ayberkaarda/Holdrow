import { describe, expect, it, vi } from 'vitest';
import { isPassing, pause, persist, problemOf, UNREACHABLE, type Result } from './problem';

describe('reading a problem', () => {
  it('takes the code and the seats', () => {
    const body = JSON.stringify({
      status: 409,
      code: 'seats_taken',
      detail: 'For people',
      seats: ['G15', 7],
    });
    expect(problemOf(409, body, null)).toEqual({
      status: 409,
      code: 'seats_taken',
      seats: ['G15'],
      retryAfter: null,
    });
  });

  it('makes one of whatever a proxy in between says', () => {
    expect(problemOf(502, '<html>Bad gateway</html>', null).code).toBe('http_502');
    expect(problemOf(429, '', '3')).toMatchObject({ code: 'rate_limited', retryAfter: 3 });
    expect(problemOf(500, 'null', null).code).toBe('http_500');
    expect(problemOf(0, '', null).code).toBe(UNREACHABLE);
  });

  it('ignores a date in Retry-After', () => {
    expect(problemOf(503, '{"code":"busy"}', 'Fri, 01 Jan 2027 12:00:00 GMT').retryAfter).toBeNull();
  });
});

describe('trying again', () => {
  const failed = (code: string, status = 503, retryAfter: string | null = null): Result<string> => ({
    ok: false,
    problem: problemOf(status, JSON.stringify({ code }), retryAfter),
  });
  const done: Result<string> = { ok: true, data: 'held' };
  const answers = (...list: Result<string>[]) =>
    vi.fn(() => Promise.resolve(list.length > 1 ? (list.shift() ?? done) : (list[0] ?? done)));
  const sleep = () => vi.fn(() => Promise.resolve());

  it('is only for what passes by itself', () => {
    expect(isPassing(problemOf(503, '{"code":"busy"}', null))).toBe(true);
    expect(isPassing(problemOf(504, '', null))).toBe(true);
    expect(isPassing(problemOf(0, '', null))).toBe(true);
    expect(isPassing(problemOf(409, '{"code":"seats_taken"}', null))).toBe(false);
    expect(isPassing(problemOf(401, '{"code":"unauthenticated"}', null))).toBe(false);
  });

  it('never comes earlier than the service asked for', () => {
    expect(pause(problemOf(429, '', '4'), 1)).toBe(4_000);
    expect(pause(problemOf(503, '', null), 1)).toBe(500);
    expect(pause(problemOf(503, '', null), 3)).toBe(2_000);
    expect(pause(problemOf(503, '', null), 20)).toBe(15_000);
  });

  it('sends the request again after a lost answer', async () => {
    const send = answers({ ok: false, problem: problemOf(0, '', null) }, failed('busy', 503, '1'), done);
    const wait = sleep();
    expect(await persist(send, wait)).toBe(done);
    expect(wait.mock.calls).toEqual([[500], [1_000]]);
  });

  it('stops at an answer that will not change', async () => {
    const send = answers(failed('seats_taken', 409), done);
    expect(await persist(send, sleep())).toMatchObject({ ok: false, problem: { code: 'seats_taken' } });
    expect(send).toHaveBeenCalledTimes(1);
  });

  it('gives up after a few times', async () => {
    const send = answers(failed('busy'));
    expect(await persist(send, sleep())).toMatchObject({ ok: false });
    expect(send).toHaveBeenCalledTimes(4);
  });

  it('leaves a long wait to the customer', async () => {
    const send = answers(failed('rate_limited', 429, '20'));
    const wait = sleep();
    expect(await persist(send, wait)).toMatchObject({ problem: { retryAfter: 20 } });
    expect(wait).not.toHaveBeenCalled();
  });
});
