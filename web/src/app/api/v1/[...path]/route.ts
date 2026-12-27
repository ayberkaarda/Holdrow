import { cookies } from 'next/headers';
import { NextResponse, type NextRequest } from 'next/server';
import { readBody } from '@/server/body';
import { isSameOrigin } from '@/server/origin';
import { route } from '@/server/paths';
import { forwarded, TIMEOUT } from '@/server/service';
import { COOKIE, sessionCookie } from '@/server/session';
import { settings } from '@/server/settings';

const PASS = 'holdrow-pass';
const LONGEST_PASS = 2_000;
const LONGEST_BODY = 4_096;

/** Passes on what is on the list in paths.ts, and adds the access token that the browser never sees. */
async function pass(
  request: NextRequest,
  { params }: { params: Promise<{ path: string[] }> },
): Promise<NextResponse> {
  const target = route(request.method, (await params).path, request.nextUrl.searchParams);
  if (!target) {
    return refuse(404, 'not_found', 'There is nothing here.');
  }
  if (request.method !== 'GET' && !isSameOrigin(request.headers)) {
    return refuse(403, 'foreign_origin', 'This request does not come from the shop.');
  }
  const token = target.isPersonal ? (await cookies()).get(COOKIE)?.value : undefined;
  if (target.isPersonal && !token) {
    return refuse(401, 'unauthenticated', 'Sign in first.');
  }
  const headers = forwarded(request.headers, token);
  const waited = request.headers.get(PASS);
  if (waited && waited.length <= LONGEST_PASS) {
    headers.set(PASS, waited);
  }
  let body: string | null = null;
  if (target.hasBody) {
    body = await readBody(request, LONGEST_BODY);
    if (body === null) {
      return refuse(413, 'too_large', 'The request is too long.');
    }
    headers.set('content-type', 'application/json');
  }
  try {
    const answer = await fetch(settings.api + target.path, {
      method: request.method,
      headers,
      body,
      cache: 'no-store',
      redirect: 'error',
      signal: AbortSignal.timeout(TIMEOUT),
    });
    const text = await answer.text();
    const response = new NextResponse(answer.status === 204 ? null : text, { status: answer.status });
    for (const name of ['content-type', 'retry-after']) {
      const value = answer.headers.get(name);
      if (value) {
        response.headers.set(name, value);
      }
    }
    response.headers.set('cache-control', 'no-store');
    if (answer.status === 401) {
      response.cookies.set(sessionCookie(request, '', 0));
    }
    return response;
  } catch {
    const response = refuse(
      503,
      'unavailable',
      'Holdrow did not answer. A change may or may not have happened.',
    );
    response.headers.set('retry-after', '2');
    return response;
  }
}

function refuse(status: number, code: string, detail: string): NextResponse {
  return NextResponse.json(
    { status, title: 'Refused', detail, code },
    { status, headers: { 'content-type': 'application/problem+json', 'cache-control': 'no-store' } },
  );
}

export { pass as GET, pass as POST, pass as DELETE };
