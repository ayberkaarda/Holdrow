'use client';

import { useRouter } from 'next/navigation';
import { useCallback, useEffect, useMemo, useReducer, useRef, useState, type ReactNode } from 'react';
import type { Availability, Hold, Seat } from '@/api/types';
import { api } from '@/lib/api';
import { useLooking, useSecondsLeft } from '@/lib/hooks';
import { isPassing, pause, persist, type Problem } from '@/lib/problem';
import { saleState, type Show } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { count, money, places } from '@/lib/words';
import { Alert } from '@/ui/Alert';
import { Button, ButtonLink } from '@/ui/Button';
import { Dialog } from '@/ui/Dialog';
import { LocalTime } from '@/ui/LocalTime';
import { Pane } from '@/ui/Pane';
import { busiest, hallOf } from './hall';
import { Held } from './Held';
import { Legend } from './Legend';
import { Lines, Sum, Total } from './Lines';
import { firstOrder, hasVanished, nextOrder, type Order, type Step } from './order';
import { SeatMap, type MapHandle } from './SeatMap';
import css from './Seats.module.css';
import { talkWhileChoosing } from './talk';

export interface Start {
  seats: Availability;
  hold: Hold | null;
  /** Tickets that the customer has for this show. */
  tickets: number;
  /** Only for a show with a waiting room. */
  pass: { value: string; until: string } | null;
  isSignedIn: boolean;
}

interface Props {
  bar: ReactNode;
  show: Show;
  map: Seat[];
  start: Start;
}

const BETWEEN_LOOKS = 4_000;

/** Choosing seats, and holding them. */
export function Seats({ bar, show, map, start }: Props) {
  const router = useRouter();
  const hall = useMemo(() => hallOf(map), [map]);
  const [order, act] = useReducer(
    (before: Order, step: Step) => nextOrder(hall.byId, before, step),
    firstOrder(start.seats, start.hold),
  );
  const [isBusy, setIsBusy] = useState(false);
  const [isAsking, setIsAsking] = useState(false);
  const [isNear, setIsNear] = useState(false);
  const [failures, setFailures] = useState(0);
  const [isPassOver, setIsPassOver] = useState(show.admittedPerMinute !== null && start.pass === null);
  const [sale, setSale] = useState(show.saleState);
  const head = useRef<HTMLHeadingElement>(null);
  const mapHandle = useRef<MapHandle>(null);
  /** Whether a request for a hold is on its way, how many were answered, and whether the last answer got lost. */
  const isAnswering = useRef(false);
  const answers = useRef(0);
  const isUnsure = useRef(false);
  const { hold, picks, held, sold, note } = order;

  const here = `/events/${show.id}/seats`;
  const limit = Math.max(0, show.seatsPerCustomer - start.tickets);
  const canChoose = !hold && !isBusy && !isPassOver && sale === 'OPEN' && limit > 0;

  const prices = useMemo(
    () => new Map(show.categories.map((c) => [c.name, money(c.amountMinor, show.currency)])),
    [show],
  );
  const amounts = useMemo(() => new Map(show.categories.map((c) => [c.name, c.amountMinor])), [show]);
  const mine = useMemo(() => {
    const ids = new Set(hold ? hold.seats.map((seat) => seat.id) : picks);
    return hall.seats.filter((seat) => ids.has(seat.id));
  }, [hall, hold, picks]);
  const lost = useMemo(
    () => new Set(note?.kind === 'refused' || note?.kind === 'gone' ? note.lost : []),
    [note],
  );
  const left = useMemo(() => {
    const free = new Map<string, number>(show.categories.map((c) => [c.name, 0]));
    for (const seat of hall.seats) {
      if (!held.has(seat.id) && !sold.has(seat.id)) {
        free.set(seat.category, (free.get(seat.category) ?? 0) + 1);
      }
    }
    return [...free];
  }, [show, hall, held, sold]);
  const empty = useMemo(() => new Set(left.filter(([, seats]) => seats === 0).map(([name]) => name)), [left]);

  useMemory(show.id, order, limit, act);

  const goToCheckout = useCallback(
    (id: string) => {
      router.push(`/checkout/${id}`);
    },
    [router],
  );

  /** Shows what the service knows, for example after somebody did something in another tab. */
  const lookAtHold = useCallback(
    async (isOther: boolean) => {
      const result = await persist(() => api.myHold(show.id));
      if (!result.ok) {
        return result.problem;
      }
      if (result.data.state === 'PAYING') {
        goToCheckout(result.data.id);
      } else {
        act({ type: 'held', hold: result.data, isOther });
      }
      return null;
    },
    [show.id, goToCheckout],
  );

  /** The button that was used last is gone when seats become held, or are not held any more. */
  const lastHold = useRef(hold?.id);
  useEffect(() => {
    if (lastHold.current === hold?.id) {
      return;
    }
    lastHold.current = hold?.id;
    if (document.activeElement === document.body) {
      head.current?.focus({ preventScroll: true });
    }
  }, [hold]);

  /** The hold is over or somebody ended it elsewhere. Says what became of it. */
  const hasEnded = async (ended: Hold) => {
    const now = await persist(() => api.findHold(ended.id));
    if (now.ok && (now.data.state === 'PAYING' || now.data.state === 'COMPLETED')) {
      goToCheckout(ended.id);
    } else if (now.ok && now.data.state === 'RELEASED') {
      act({ type: 'ended', hold: ended.id, how: 'released' });
    } else if (
      !now.ok ||
      now.data.state === 'EXPIRED' ||
      Date.parse(now.data.expiresAt) <= Date.parse(now.data.now)
    ) {
      act({ type: 'ended', hold: ended.id, how: 'expired' });
    }
    setIsAsking(false);
  };

  const lookAtSeats = async () => {
    const before = answers.current;
    const result = await api.availability(show.id);
    if (!result.ok) {
      setFailures((n) => n + 1);
      return Math.max(BETWEEN_LOOKS, pause(result.problem, failures + 1));
    }
    setFailures(0);
    setSale(saleState(show, Date.parse(result.data.asOf)));
    // While seats are being held, and in a look from before the answer, they can already be this customer's.
    if (isAnswering.current || before !== answers.current) {
      return BETWEEN_LOOKS;
    }
    if (isUnsure.current && picks.some((seat) => result.data.held.includes(seat))) {
      const problem = await lookAtHold(false);
      if (!problem || isPassing(problem)) {
        return BETWEEN_LOOKS;
      }
      isUnsure.current = false;
    }
    act({ type: 'look', seats: result.data });
    if (hold && !isBusy && hasVanished(hold, result.data)) {
      await hasEnded(hold);
    }
    return BETWEEN_LOOKS;
  };
  useLooking(lookAtSeats, true);

  const askToHold = async () => {
    if (!start.isSignedIn) {
      router.push(signInAddress(here));
      return;
    }
    setIsBusy(true);
    isAnswering.current = true;
    const result = await persist(() => api.hold(show.id, picks, start.pass?.value ?? null));
    isAnswering.current = false;
    answers.current += 1;
    isUnsure.current = !result.ok && isPassing(result.problem);
    setIsBusy(false);
    if (result.ok) {
      act({ type: 'held', hold: result.data });
      return;
    }
    await explain(result.problem);
  };

  const explain = async (problem: Problem) => {
    switch (problem.code) {
      case 'seats_taken':
        act({ type: 'refused', lost: problem.seats });
        return;
      case 'unauthenticated':
        router.push(signInAddress(here, 'again'));
        return;
      case 'hold_exists':
      case 'payment_running':
        if (await lookAtHold(true)) {
          act({ type: 'problem', problem });
        }
        return;
      case 'pass_required':
      case 'pass_invalid':
      case 'pass_expired':
        setIsPassOver(true);
        return;
      case 'purchase_limit':
        act({ type: 'problem', problem });
        router.refresh();
        return;
      default:
        act({ type: 'problem', problem });
    }
  };

  const release = async () => {
    if (!hold) {
      return;
    }
    setIsBusy(true);
    const result = await persist(() => api.release(hold.id));
    setIsBusy(false);
    setIsAsking(false);
    if (result.ok) {
      act({ type: 'ended', hold: hold.id, how: 'released' });
      setTimeout(() => head.current?.focus());
    } else {
      await explain(result.problem);
    }
  };

  const toggle = useCallback(
    (seat: string) => {
      act({ type: 'toggle', seat, limit });
    },
    [limit],
  );

  const passLeft = useSecondsLeft(isPassOver ? null : (start.pass?.until ?? null), start.seats.asOf, () => {
    setIsPassOver(true);
  });

  const n = mine.length;
  const total = mine.reduce((sum, seat) => sum + (amounts.get(seat.category) ?? 0), 0);
  const totalText = money(hold ? hold.totalMinor : total, show.currency);
  const talk = talkWhileChoosing({
    show,
    sale,
    order,
    byId: hall.byId,
    limit,
    tickets: start.tickets,
    isPassOver,
    left,
  });
  const nothing = left.every(([, seats]) => seats === 0);
  const holdLabel = isBusy
    ? `Holding ${count(n, 'seat')}`
    : n
      ? `Hold ${count(n, 'seat')}`
      : nothing
        ? 'Nothing to hold'
        : 'Choose a seat';
  const middle = n > 0 && {
    x: mine.reduce((sum, seat) => sum + seat.x, 0) / n,
    y: mine.reduce((sum, seat) => sum + seat.y, 0) / n,
  };
  const lines = mine.map((seat) => ({ seat, price: prices.get(seat.category) ?? '' }));

  const side = (
    <div className={css.order}>
      <div className={css.head}>
        {hold ? (
          <Held
            title={head}
            hold={hold}
            first={start.seats.asOf}
            note={
              note?.kind === 'other-hold' ? 'You held these before. Release them to choose others.' : null
            }
            onOver={() => void hasEnded(hold)}
          />
        ) : (
          <div role="status">
            <h2 ref={head} tabIndex={-1} className={css.talk} data-tone={talk.tone}>
              {talk.tone && <Alert className={css.alert} />}
              {talk.head}
            </h2>
            <p className={css.hint}>
              {talk.hint}
              {start.pass && !isPassOver && !note && (
                <>
                  {' '}
                  <span className={css.pass}>
                    Hold them by <LocalTime at={start.pass.until} className={css.by} />, or your pass expires.
                  </span>
                </>
              )}
            </p>
            <p className={css.hidden}>
              {passLeft > 0 && passLeft < 60 && 'Your pass expires in less than a minute.'}
            </p>
          </div>
        )}
      </div>
      <Lines lines={lines} />
      <div className={css.end}>
        <Total text={totalText} />
        {n > 0 && <Sum lines={lines} total={totalText} />}
        <div className={css.buttons}>
          {hold ? (
            <>
              <ButtonLink href={`/checkout/${hold.id}`}>Continue to payment</ButtonLink>
              <Button
                kind="plain"
                className={css.release}
                onClick={() => {
                  setIsAsking(true);
                }}
              >
                Release<span className={css.wide}>&nbsp;{count(n, 'seat')}</span>
              </Button>
            </>
          ) : isPassOver && sale !== 'CLOSED' ? (
            <ButtonLink href={`/events/${show.id}`}>Go to the waiting room</ButtonLink>
          ) : limit === 0 ? (
            <ButtonLink href="/tickets">See my tickets</ButtonLink>
          ) : sale !== 'OPEN' ? (
            <Button disabled>{sale === 'CLOSED' ? 'Not on sale any more' : 'Not on sale yet'}</Button>
          ) : (
            <Button disabled={isBusy || n === 0} onClick={() => void askToHold()}>
              {holdLabel}
            </Button>
          )}
        </div>
        <p className={css.limit}>Each person can buy {count(show.seatsPerCustomer, 'seat')} for this show.</p>
      </div>
    </div>
  );

  return (
    <>
      <Pane bar={bar} show={show} isHeading side={side} sideLabel="Your order">
        <div className={css.map}>
          <SeatMap
            ref={mapHandle}
            hall={hall}
            venue={show.venue.name}
            isHeld={hold !== null}
            mine={mine}
            lost={lost}
            held={held}
            sold={sold}
            prices={prices}
            empty={empty}
            canChoose={canChoose}
            isNear={isNear}
            onNear={setIsNear}
            onToggle={toggle}
          />
        </div>
        <div className={css.below} data-near={isNear || undefined}>
          {middle && (
            <button type="button" className={css.zoom} onClick={() => mapHandle.current?.zoom(middle)}>
              Zoom in on your seats
            </button>
          )}
          <Legend isStale={failures > 1} />
          {!hold && (
            <div role="group" aria-label="Zoom in on an area" className={css.areas}>
              {left.map(([category, seats]) => (
                <button
                  key={category}
                  type="button"
                  className={css.area}
                  disabled={seats === 0}
                  onClick={() => {
                    const free = hall.seats.filter(
                      (seat) => seat.category === category && !held.has(seat.id) && !sold.has(seat.id),
                    );
                    const seat = busiest(free);
                    if (seat) {
                      mapHandle.current?.zoom(seat);
                    }
                  }}
                >
                  <span className={css.areaName}>
                    <span>{category}</span>
                    <span>{prices.get(category)}</span>
                  </span>
                  <span className={css.areaLeft}>{seats ? `${seats} left` : 'None left'}</span>
                </button>
              ))}
            </div>
          )}
        </div>
      </Pane>
      {isAsking && hold && (
        <Dialog
          title={n === 1 ? 'Release your seat?' : `Release your ${n} seats?`}
          text={`${places(mine)} ${n === 1 ? 'goes' : 'go'} back on sale at once, and someone else can take ${
            n === 1 ? 'it' : 'them'
          }.${isPassOver ? ' You would have to join the line again.' : ''}`}
          stay={n === 1 ? 'Keep my seat' : 'Keep my seats'}
          go={`Release ${count(n, 'seat')}`}
          isBusy={isBusy}
          onStay={() => {
            setIsAsking(false);
          }}
          onGo={() => void release()}
        />
      )}
    </>
  );
}

/** Keeps the chosen seats while the customer signs in or reloads the page. Only in this tab. */
function useMemory(event: string, order: Order, limit: number, act: (step: Step) => void): void {
  const key = `holdrow:chosen:${event}`;
  const isRead = useRef(false);
  const { hold, picks } = order;
  useEffect(() => {
    if (!isRead.current) {
      isRead.current = true;
      const known = readList(sessionStorage.getItem(key));
      if (known.length > 0) {
        act({ type: 'restore', seats: known, limit });
        return;
      }
    }
    if (hold || picks.length === 0) {
      sessionStorage.removeItem(key);
    } else {
      sessionStorage.setItem(key, JSON.stringify(picks));
    }
  }, [key, hold, picks, limit, act]);
}

function readList(text: string | null): string[] {
  try {
    const list: unknown = JSON.parse(text ?? '[]');
    return Array.isArray(list) ? list.filter((seat): seat is string => typeof seat === 'string') : [];
  } catch {
    return [];
  }
}
