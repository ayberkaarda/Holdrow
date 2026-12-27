import { useSyncExternalStore } from 'react';

/**
 * Where two columns have room and seats are large enough to hit. The style sheets use the same condition, because CSS
 * cannot give one a name: (min-width: 1360px), (min-width: 1180px) and (pointer: fine)
 */
const WIDE = '(min-width: 1360px), (min-width: 1180px) and (pointer: fine)';

/** Null on the server and until the page is alive. */
export function useIsWide(): boolean | null {
  return useSyncExternalStore(
    (changed) => {
      const query = matchMedia(WIDE);
      query.addEventListener('change', changed);
      return () => {
        query.removeEventListener('change', changed);
      };
    },
    () => matchMedia(WIDE).matches,
    () => null,
  );
}
