import 'server-only';
import { notFound, redirect } from 'next/navigation';
import type { Problem, Result } from '@/lib/problem';
import { signInAddress } from '@/lib/sign-in';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

/** An ID out of an address, before it becomes part of another one. */
export function idOf(value: string): string {
  if (!UUID.test(value)) {
    notFound();
  }
  return value;
}

/** Goes where a problem of a page is explained, or returns it if the page has to. */
export function settle(problem: Problem, here: string): Problem {
  if (problem.status === 404 || problem.status === 400) {
    notFound();
  }
  if (problem.status === 401) {
    redirect(signInAddress(here, 'again'));
  }
  return problem;
}

/** The data, or null if there is none. */
export function orNothing<T>(result: Result<T>): Result<T | null> {
  return !result.ok && result.problem.status === 404 ? { ok: true, data: null } : result;
}
