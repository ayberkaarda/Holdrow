import { createServer, get, type IncomingHttpHeaders } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, it } from 'vitest';
import { noteAddresses, PEER } from './address';

it('writes down who is connected, over whatever a browser sent', async () => {
  noteAddresses();
  const server = createServer((_, response) => response.end());
  const seen = new Promise<IncomingHttpHeaders>((resolve) => {
    server.on('request', (request) => {
      resolve(request.headers);
    });
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  get(
    { port: (server.address() as AddressInfo).port, host: '127.0.0.1', headers: { [PEER]: '8.8.8.8' } },
    (r) => r.resume(),
  );
  expect((await seen)[PEER]).toBe('127.0.0.1');
  server.close();
});
