import 'server-only';
import { cookies } from 'next/headers';
import { cache } from 'react';
import { nameIn } from './token';

export const COOKIE = 'holdrow_session';

export interface Session {
  token: string;
  name: string;
}

/** Who is signed in. The name is only shown: whether the token is good is for the service to say. */
export const session = cache(async (): Promise<Session | null> => {
  const token = (await cookies()).get(COOKIE)?.value;
  const name = token ? nameIn(token, Date.now()) : null;
  return token && name ? { token, name } : null;
});

/** Scripts cannot read the cookie, and other sites cannot make the browser send it with a request that changes something. */
export function sessionCookie(request: Request, value: string, maxAge: number) {
  return {
    name: COOKIE,
    value,
    maxAge,
    path: '/',
    httpOnly: true,
    sameSite: 'lax' as const,
    secure: isSecure(request),
  };
}

function isSecure(request: Request): boolean {
  const forwarded = request.headers.get('x-forwarded-proto')?.split(',')[0]?.trim();
  return (forwarded ?? new URL(request.url).protocol.replace(':', '')) === 'https';
}
