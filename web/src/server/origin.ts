/**
 * Whether a request that changes something comes from a page of this shop. Browsers say so in Sec-Fetch-Site, which no
 * page can change. Older ones send at least the Origin. A client that sends neither is refused.
 */
export function isSameOrigin(headers: Headers): boolean {
  const site = headers.get('sec-fetch-site');
  if (site !== null) {
    return site === 'same-origin';
  }
  const origin = headers.get('origin');
  const host = headers.get('host');
  if (!origin || !host || !URL.canParse(origin)) {
    return false;
  }
  return new URL(origin).host === host;
}
