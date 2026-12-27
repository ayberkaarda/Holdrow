import { NextResponse, type NextRequest } from 'next/server';
import { cleanName, localPath, signInAddress } from '@/lib/sign-in';
import { readBody } from '@/server/body';
import { isSameOrigin } from '@/server/origin';
import { sessionCookie } from '@/server/session';
import { settings } from '@/server/settings';

/** Signs in with a name, from an ordinary form. The sandbox gives a token to everybody who asks. */
export async function POST(request: NextRequest): Promise<NextResponse> {
  if (!isSameOrigin(request.headers)) {
    return new NextResponse('This request does not come from the shop.', { status: 403 });
  }
  const form = new URLSearchParams((await readBody(request, 4_096)) ?? '');
  const next = localPath(form.get('next'));
  const name = cleanName(form.get('name'));
  if (!name) {
    return see(signInAddress(next, 'name'));
  }
  try {
    const answer = await fetch(`${settings.sandbox}/tokens`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      // Only the name: a request for an organizer is not possible from here.
      body: JSON.stringify({ subject: name }),
      cache: 'no-store',
      signal: AbortSignal.timeout(5_000),
    });
    if (!answer.ok) {
      return see(signInAddress(next, 'away'));
    }
    const token = (await answer.json()) as { accessToken: string; expiresInSeconds: number };
    const response = see(next);
    response.cookies.set(sessionCookie(request, token.accessToken, token.expiresInSeconds));
    return response;
  } catch {
    return see(signInAddress(next, 'away'));
  }
}

/** A path without a host, because this server does not know under which name the browser reached it. */
function see(path: string): NextResponse {
  return new NextResponse(null, { status: 303, headers: { location: path } });
}
