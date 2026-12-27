import 'server-only';

function address(name: string, fallback: string): string {
  const value = process.env[name]?.trim();
  return (value ? value : fallback).replace(/\/+$/, '');
}

/** Read when they are needed, so one image runs everywhere. */
export const settings = {
  /** Holdrow itself. */
  get api() {
    return address('API', 'http://localhost:28081');
  },
  /** The sandbox that stands in for an identity provider. */
  get sandbox() {
    return address('SANDBOX', 'http://localhost:28070');
  },
  /** The service does not know where halls are, so dates of shows are in this time zone. */
  get zone() {
    return process.env['ZONE']?.trim() || 'Europe/Berlin';
  },
  /** How many proxies of our own are in front of this server, see address.ts. */
  get proxies() {
    const count = Number(process.env['PROXIES'] ?? 0);
    return Number.isInteger(count) && count > 0 ? count : 0;
  },
};
