'use client';

import { useRouter } from 'next/navigation';
import { useEffect, useState, useTransition } from 'react';
import type { Problem } from '@/lib/problem';
import { talkAbout } from '@/lib/talk';
import { Big } from './Big';
import { Button } from './Button';
import css from './Trouble.module.css';

/** There is nothing to show because the service did not answer, or did not want to. */
export function Trouble({ problem }: { problem: Problem }) {
  const router = useRouter();
  const [isLoading, load] = useTransition();
  // Waits as long as the service asked for, so that trying again can work.
  const [left, setLeft] = useState(Math.min(problem.retryAfter ?? 0, 120));
  useEffect(() => {
    if (left <= 0) {
      return;
    }
    const timer = setTimeout(() => {
      setLeft(left - 1);
    }, 1000);
    return () => {
      clearTimeout(timer);
    };
  }, [left]);
  const talk = talkAbout(problem);
  const isRead = problem.code === 'rate_limited' || problem.code === 'busy';
  return (
    <div className={css.trouble}>
      <Big title={talk.head} isLong>
        {isRead
          ? 'Your seats and tickets are safe. Please try again in a moment.'
          : 'Your seats and tickets are safe. It is usually back within a minute.'}
      </Big>
      <Button
        disabled={isLoading || left > 0}
        onClick={() => {
          load(() => {
            router.refresh();
          });
        }}
      >
        {left > 0 ? `Try again in ${left} s` : isLoading ? 'Trying' : 'Try again'}
      </Button>
    </div>
  );
}
