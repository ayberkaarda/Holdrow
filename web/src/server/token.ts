/** The name in an access token, or null if it is over or unreadable. Does not check the signature. */
export function nameIn(token: string, now: number): string | null {
  try {
    const claims = JSON.parse(Buffer.from(token.split('.')[1] ?? '', 'base64url').toString('utf8')) as {
      sub?: unknown;
      exp?: unknown;
    };
    return typeof claims.sub === 'string' && typeof claims.exp === 'number' && claims.exp * 1000 > now
      ? claims.sub
      : null;
  } catch {
    return null;
  }
}
