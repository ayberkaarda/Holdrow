import { subscribe } from 'node:diagnostics_channel';
import type { IncomingMessage } from 'node:http';

/** Set by this server on every request, whatever the browser sent under this name. */
export const PEER = 'x-holdrow-peer';

/**
 * Next.js does not tell route handlers who is connected, and keeps an X-Forwarded-For that a browser made up. Node.js
 * announces each request before anybody handles it, so this is the moment to write down the address of the connection.
 */
export function noteAddresses(): void {
  subscribe('http.server.request.start', (message) => {
    const { request } = message as { request: IncomingMessage };
    request.headers[PEER] = request.socket.remoteAddress ?? '';
  });
}

/**
 * The address that Holdrow counts requests for. It is the only one that is passed on, so nothing that a browser wrote
 * into X-Forwarded-For arrives there.
 *
 * Without a proxy in front, that is the address of the connection. With `proxies` of our own in front, each of them
 * added the address that it saw at the end of X-Forwarded-For, so only that many entries from the right can be
 * believed. The browser controls everything to the left of them.
 */
export function clientAddress(headers: Headers, proxies: number): string | null {
  const peer = headers.get(PEER)?.trim() ?? '';
  const chain = (headers.get('x-forwarded-for') ?? '')
    .split(',')
    .map((entry) => entry.trim())
    .filter(Boolean);
  const address = proxies > 0 ? (chain.at(-proxies) ?? peer) : peer;
  // An IPv4 address of a socket that listens for both kinds.
  const plain = address.replace(/^::ffff:(?=\d+\.)/i, '');
  return /^[0-9a-f.:]{2,45}$/i.test(plain) ? plain : null;
}
