/** Only places in this shop. "//host" and "/\host" lead somewhere else in a browser. */
export function localPath(value: string | null | undefined): string {
  if (!value?.startsWith('/') || value.length > 500) {
    return '/';
  }
  const base = 'http://shop.invalid';
  const url = URL.canParse(value, base) ? new URL(value, base) : null;
  return url?.origin === base && !url.pathname.startsWith('//') && !url.pathname.startsWith('/api/')
    ? url.pathname + url.search
    : '/';
}

const LONGEST_NAME = 60;

/** The name as it will be the account, or null if there is nothing left of it. */
export function cleanName(value: string | null): string | null {
  const name = (value ?? '')
    .normalize('NFC')
    .replace(/[\p{C}\s]+/gu, ' ')
    .trim();
  return name && name.length <= LONGEST_NAME ? name : null;
}

export type SignInNote = 'name' | 'away' | 'again';

export function signInAddress(next: string, note?: SignInNote): string {
  const query = new URLSearchParams({ next, ...(note && { note }) });
  return `/sign-in?${query.toString()}`;
}
