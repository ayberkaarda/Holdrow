'use client';

import { useRouter } from 'next/navigation';
import { useLooking } from '@/lib/hooks';

const PAUSE = 3_000;

/** Reads a page again as long as something on it is under way. */
export function Refresh() {
  const router = useRouter();
  useLooking(
    () => {
      router.refresh();
      return Promise.resolve(PAUSE);
    },
    true,
    PAUSE,
  );
  return null;
}
