import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { clock } from './api';
import { secondsUntil } from './clock';

const never = () => () => undefined;

/** False on the server and until the page is alive. For what only the browser knows. */
export function useIsAlive(): boolean {
  return useSyncExternalStore(
    never,
    () => true,
    () => false,
  );
}

/**
 * Seconds until a moment by the clock of the service. `then` is called once when it is over.
 *
 * @param first the time when the server made this page, used until the clock is set
 */
export function useSecondsLeft(until: string | null, first: string, then: () => void): number {
  const [now, setNow] = useState(() => Date.parse(first));
  const over = useRef(then);
  const arrived = useRef(0);
  useEffect(() => {
    arrived.current = performance.now();
  }, [first]);
  useEffect(() => {
    over.current = then;
  });
  useEffect(() => {
    if (until === null) {
      return;
    }
    let isTold = false;
    const tick = () => {
      const time = clock.now() ?? Date.parse(first) + performance.now() - arrived.current;
      setNow(time);
      if (secondsUntil(until, time) === 0 && !isTold) {
        isTold = true;
        over.current();
      }
    };
    tick();
    const timer = setInterval(tick, 250);
    return () => {
      clearInterval(timer);
    };
  }, [until, first]);
  return until === null ? 0 : secondsUntil(until, now);
}

/**
 * Looks again and again, but only while somebody can see the page and never twice at once. The look says how many
 * milliseconds to wait for the next one, or null for the last one. Coming back to the page looks at once.
 *
 * @param alsoHidden for what must not be missed, even if the page is in a tab behind others
 */
export function useLooking(
  look: () => Promise<number | null>,
  isOn: boolean,
  wait = 0,
  alsoHidden = false,
): void {
  const current = useRef(look);
  useEffect(() => {
    current.current = look;
  });
  useEffect(() => {
    if (!isOn) {
      return;
    }
    let timer: ReturnType<typeof setTimeout> | undefined;
    let isBusy = false;
    let isOver = false;
    let due = Date.now() + wait;
    const plan = () => {
      clearTimeout(timer);
      if (!isOver && !isBusy && (alsoHidden || document.visibilityState === 'visible')) {
        timer = setTimeout(() => void run(), Math.max(0, due - Date.now()));
      }
    };
    const run = async () => {
      isBusy = true;
      const pause = await current.current();
      isBusy = false;
      isOver ||= pause === null;
      due = Date.now() + (pause ?? 0);
      plan();
    };
    plan();
    document.addEventListener('visibilitychange', plan);
    return () => {
      isOver = true;
      clearTimeout(timer);
      document.removeEventListener('visibilitychange', plan);
    };
  }, [isOn, wait, alsoHidden]);
}
