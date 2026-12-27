'use client';

import { useRouter } from 'next/navigation';
import { Fragment, useEffect, useRef, useState, type ReactNode } from 'react';

/** Pages that somebody has left, by the time when the server made them. */
const left = new Set<string>();

interface Props {
  /** When the server made this page. */
  made: string;
  children: ReactNode;
}

/**
 * The Back button shows a page as it was when it arrived, but seats and payments change. A page that comes back is
 * asked for again, and starts from what the server says then.
 */
export function Fresh({ made, children }: Props) {
  const router = useRouter();
  const [isBack] = useState(() => left.has(made));
  const leaving = useRef<ReturnType<typeof setTimeout>>(undefined);
  useEffect(() => {
    if (isBack) {
      router.refresh();
    }
  }, [isBack, router]);
  useEffect(() => {
    // React's strict mode leaves each page once for a moment, which does not count.
    clearTimeout(leaving.current);
    return () => {
      leaving.current = setTimeout(() => left.add(made));
    };
  }, [made]);
  return <Fragment key={isBack ? made : 'first'}>{children}</Fragment>;
}
