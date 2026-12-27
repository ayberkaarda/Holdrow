/** Why something did not work. Programs look at the code, never at texts. */
export interface Problem {
  /** 0 if there was no answer. */
  status: number;
  code: string;
  /** The seats that were in the way. */
  seats: string[];
  /** Seconds to wait before asking again, if the service said so. */
  retryAfter: number | null;
}

export type Result<T> = { ok: true; data: T } | { ok: false; problem: Problem };

/** Nobody answered, so nobody knows whether a change happened. */
export const UNREACHABLE = 'unreachable';

/** Reads an RFC 9457 problem. Something else, like the page of a proxy in between, becomes a problem as well. */
export function problemOf(status: number, body: string, retryAfter: string | null): Problem {
  let code = status === 0 ? UNREACHABLE : status === 429 ? 'rate_limited' : `http_${status}`;
  let seats: string[] = [];
  try {
    const sent = JSON.parse(body) as { code?: unknown; seats?: unknown } | null;
    if (typeof sent?.code === 'string') {
      code = sent.code;
    }
    if (Array.isArray(sent?.seats)) {
      seats = sent.seats.filter((seat): seat is string => typeof seat === 'string');
    }
  } catch {
    // Not JSON. The status says enough.
  }
  const seconds = retryAfter !== null && /^\d{1,5}$/.test(retryAfter.trim()) ? Number(retryAfter) : null;
  return { status, code, seats, retryAfter: seconds };
}

const PASSING = new Set([UNREACHABLE, 'unavailable', 'busy', 'rate_limited', 'internal_error']);

/** Whether the same request may work a little later. */
export function isPassing({ code, status }: Problem): boolean {
  return PASSING.has(code) || status >= 502;
}

/** How long to wait before the next attempt, in milliseconds. Never less than the service asked for. */
export function pause(problem: Problem, attempt: number): number {
  return Math.max((problem.retryAfter ?? 0) * 1000, Math.min(500 * 2 ** (attempt - 1), 15_000));
}

const ATTEMPTS = 4;
/** Longer than this is for people to decide. */
const LONGEST = 5_000;

/**
 * Sends a request again if its answer was lost or the service was too busy. Only for requests that can be repeated
 * without harm, which are all of ours: holding the same seats and paying for the same hold give the first result again.
 */
export async function persist<T>(
  send: () => Promise<Result<T>>,
  sleep: (ms: number) => Promise<void> = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
): Promise<Result<T>> {
  for (let attempt = 1; ; attempt++) {
    const result = await send();
    if (result.ok || !isPassing(result.problem) || attempt === ATTEMPTS) {
      return result;
    }
    const wait = pause(result.problem, attempt);
    if (wait > LONGEST) {
      return result;
    }
    await sleep(wait);
  }
}
