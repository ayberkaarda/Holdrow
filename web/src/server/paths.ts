export interface Route {
  /** Path and query at the service, built from what was checked and never copied from the request. */
  path: string;
  /** Whether it is about the customer. Only these get the access token. */
  isPersonal: boolean;
  hasBody: boolean;
}

type Method = 'GET' | 'POST' | 'DELETE';

const ID = '{id}';
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

/** Everything that a browser can reach. Setting up halls and events is not here. */
const OPEN: { method: Method; path: string; isPersonal?: true; hasBody?: true; limit?: true }[] = [
  { method: 'GET', path: `events/${ID}` },
  { method: 'GET', path: `events/${ID}/availability` },
  { method: 'POST', path: `events/${ID}/line`, isPersonal: true },
  { method: 'GET', path: `events/${ID}/line/mine`, isPersonal: true },
  { method: 'DELETE', path: `events/${ID}/line/mine`, isPersonal: true },
  { method: 'POST', path: `events/${ID}/holds`, isPersonal: true, hasBody: true },
  { method: 'GET', path: `events/${ID}/holds/mine`, isPersonal: true },
  { method: 'GET', path: `holds/${ID}`, isPersonal: true },
  { method: 'DELETE', path: `holds/${ID}`, isPersonal: true },
  { method: 'POST', path: `holds/${ID}/purchase`, isPersonal: true, hasBody: true },
  { method: 'GET', path: 'purchases', isPersonal: true, limit: true },
  { method: 'GET', path: `purchases/${ID}`, isPersonal: true },
  { method: 'POST', path: `purchases/${ID}/cancel`, isPersonal: true },
];

/** Where a request goes, or null if nobody may send it there. */
export function route(method: string, segments: readonly string[], query: URLSearchParams): Route | null {
  const shape = segments.map((segment) => (UUID.test(segment) ? ID : segment)).join('/');
  // Nobody can write {id} into the address and have it pass as an ID.
  if (segments.some((segment) => !UUID.test(segment) && !/^[a-z]+$/.test(segment))) {
    return null;
  }
  const found = OPEN.find((open) => open.method === method && open.path === shape);
  if (!found) {
    return null;
  }
  const limit = query.get('limit');
  const suffix = found.limit && limit !== null && /^\d{1,3}$/.test(limit) ? `?limit=${limit}` : '';
  return {
    path: `/v1/${segments.join('/')}${suffix}`,
    isPersonal: found.isPersonal ?? false,
    hasBody: found.hasBody ?? false,
  };
}
