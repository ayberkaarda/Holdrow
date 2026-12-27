'use client';

import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { Place } from '@/api/types';
import { api } from '@/lib/api';
import { clockFace } from '@/lib/clock';
import { useLooking, useSecondsLeft } from '@/lib/hooks';
import { isPassing, pause, persist, type Problem } from '@/lib/problem';
import type { Show } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { talkAbout } from '@/lib/talk';
import { count, duration, number, ordinal } from '@/lib/words';
import { Alert } from '@/ui/Alert';
import { Big } from '@/ui/Big';
import { Button, ButtonLink } from '@/ui/Button';
import { Dialog } from '@/ui/Dialog';
import { LocalTime, localTime } from '@/ui/LocalTime';
import { Pane } from '@/ui/Pane';
import css from './Line.module.css';
import { LineFigure } from './LineFigure';

interface Props {
  bar: ReactNode;
  show: Show;
  perMinute: number;
  /** Null for somebody who has never been in this line. */
  start: Place | null;
  isSignedIn: boolean;
  /** Seats that can be had, and all seats. */
  seats: { free: number; all: number } | null;
  /** The time when the server made this page. */
  now: string;
}

/** How long a pass is good (docs/architecture.md). The service only says so once it has given one. */
const PASS_SECONDS = 300;

/** The place is what people wait for. How many seats are left matters less. */
const LOOKS_PER_COUNT = 5;

/** The waiting room: a place in line, then a pass. */
export function Line({ bar, show, perMinute, start, isSignedIn, seats: firstSeats, now }: Props) {
  const router = useRouter();
  const [seen, setSeen] = useState({ place: start, at: Date.parse(now) });
  const [seats, setSeats] = useState(firstSeats);
  const [problem, setProblem] = useState<Problem | null>(null);
  const [isAsking, setIsAsking] = useState(false);
  const [isBusy, setIsBusy] = useState(false);
  const [isPassOver, setIsPassOver] = useState(false);
  const title = useRef<HTMLHeadingElement>(null);
  const failures = useRef(0);
  const looks = useRef(0);

  const { place } = seen;
  const state = place?.state ?? null;
  const isWaiting = state === 'WAITING';
  const here = `/events/${show.id}`;
  const see = (next: Place) => {
    setSeen({ place: next, at: Date.now() });
    setIsPassOver(false);
    if (next.state !== 'WAITING') {
      setIsAsking(false);
    }
  };

  /** Also sets the clock, which the time on a pass needs. */
  const countSeats = async () => {
    const result = await api.availability(show.id);
    if (result.ok) {
      const taken = result.data.held.length + result.data.sold.length;
      setSeats((before) => before && { ...before, free: before.all - taken });
    }
  };

  /** The service says when to ask again, and nobody gains anything by asking earlier. */
  const look = async () => {
    const result = await api.myPlace(show.id);
    if (result.ok) {
      failures.current = 0;
      setProblem(null);
      see(result.data);
      looks.current += 1;
      if (looks.current % LOOKS_PER_COUNT === 0 || result.data.state !== 'WAITING') {
        void countSeats();
      }
      if (isPassOver && result.data.state === 'ADMITTED') {
        setIsPassOver(true);
        return 1_000;
      }
      return result.data.askAgainSeconds === null ? null : result.data.askAgainSeconds * 1000;
    }
    if (result.problem.code === 'unauthenticated') {
      router.push(signInAddress(here, 'again'));
      return null;
    }
    setProblem(result.problem);
    failures.current += 1;
    return isPassing(result.problem) ? pause(result.problem, failures.current + 1) : null;
  };
  // Whoever keeps the page open in a tab behind others must not miss their turn.
  useLooking(look, isWaiting, (start?.askAgainSeconds ?? 2) * 1000, true);
  // The service has the last word about the end of a pass.
  useLooking(look, isPassOver);
  useEffect(() => {
    if (state !== 'ADMITTED') {
      return;
    }
    const before = document.title;
    const mine = `It is your turn: ${show.name}`;
    document.title = mine;
    return () => {
      // The next page may have set its own already.
      if (document.title === mine) {
        document.title = before;
      }
    };
  }, [state, show.name]);

  const passLeft = useSecondsLeft(place?.passExpiresAt ?? null, now, () => {
    setIsPassOver(true);
  });

  const join = async () => {
    setIsBusy(true);
    const result = await persist(() => api.join(show.id));
    setIsBusy(false);
    if (result.ok) {
      setProblem(null);
      see(result.data);
      setTimeout(() => title.current?.focus());
    } else if (result.problem.code === 'unauthenticated') {
      router.push(signInAddress(here, 'again'));
    } else {
      setProblem(result.problem);
    }
  };

  const leave = async () => {
    setIsBusy(true);
    const result = await persist(() => api.leave(show.id));
    if (result.ok) {
      const left = await persist(() => api.myPlace(show.id));
      if (left.ok) {
        see(left.data);
      }
      setProblem(null);
      setTimeout(() => title.current?.focus());
    } else {
      setProblem(result.problem);
    }
    setIsBusy(false);
    setIsAsking(false);
  };

  const wait = place?.waitSeconds ?? 0;
  const turn = seen.at + wait * 1000;
  const upTo = `up to ${count(show.seatsPerCustomer, 'seat')}`;
  const isClosed =
    state === 'SALE_CLOSED' || (!isWaiting && state !== 'ADMITTED' && show.saleState === 'CLOSED');
  const talk = problem && talkAbout(problem);

  const joinButton = isSignedIn ? (
    <Button disabled={isBusy} onClick={() => void join()}>
      {state === null ? 'Join the line' : 'Join the line again'}
    </Button>
  ) : (
    <ButtonLink href={signInAddress(here)}>Sign in to join the line</ButtonLink>
  );
  const action = isClosed ? (
    <ButtonLink href="/" kind="quiet">
      See other shows
    </ButtonLink>
  ) : isWaiting ? (
    <Button
      kind="quiet"
      onClick={() => {
        setIsAsking(true);
      }}
    >
      Leave the line
    </Button>
  ) : state === 'ADMITTED' ? (
    <ButtonLink href={`${here}/seats`}>Choose seats</ButtonLink>
  ) : (
    joinButton
  );

  const free = seats && `${number(seats.free)} of ${number(seats.all)}`;
  const side = (
    <div className={css.side}>
      {isClosed ? (
        <div className={css.next}>
          <h2>Sale ended</h2>
          <p className={css.passText}>{show.closes}</p>
        </div>
      ) : (
        <div className={css.next}>
          <h2>What happens next</h2>
          <Next show={show} isWaiting={isWaiting} turn={turn} passUntil={place?.passExpiresAt ?? null} />
        </div>
      )}
      {(isWaiting || state === 'ADMITTED') && (
        <div className={css.pass}>
          <h2>Your pass</h2>
          <p className={css.passTime}>
            {isWaiting ? (
              <>
                At about <LocalTime at={turn} />
              </>
            ) : (
              <>
                Until <LocalTime at={place?.passExpiresAt ?? turn} />
              </>
            )}
          </p>
          <p className={css.passText}>
            It works only in your account.<span className={css.wide}> Nobody else can use it.</span>
          </p>
        </div>
      )}
      <div className={css.end}>
        {talk && (
          <p role="status" className={css.problem}>
            <Alert className={css.alert} />
            <span>
              <strong>{talk.head}.</strong> {talk.hint}
              {isWaiting && ' You keep your place.'}
            </span>
          </p>
        )}
        {free && !isClosed && (
          <p className={css.seats}>
            {free} seats are available now.{isWaiting && ' Seats are not reserved while you wait.'}
          </p>
        )}
        <div className={css.action} data-in-main={!isWaiting || undefined}>
          {action}
        </div>
      </div>
    </div>
  );

  return (
    <>
      <Pane bar={bar} show={show} side={side} sideLabel="The waiting room">
        <div className={css.main} data-waiting={isWaiting || undefined}>
          {isWaiting && place?.position ? (
            <>
              <Big
                ref={title}
                title={
                  place.position === 1
                    ? 'You are next in line'
                    : `You are\u00a0${ordinal(place.position)} in\u00a0line`
                }
              >
                {show.saleState === 'NOT_YET_OPEN' && `The sale opens on ${show.opens}. `}
                {wait < 60 ? (
                  <>
                    You go in <strong>within a minute</strong>.
                  </>
                ) : (
                  <>
                    You go in at about{' '}
                    <strong>
                      <LocalTime at={turn} />
                    </strong>
                    {wait < 5400 && `, ${count(Math.round(wait / 60), 'minute')} from now`}.
                  </>
                )}
              </Big>
              <LineFigure position={place.position} perMinute={perMinute} turn={turn} updated={seen.at} />
              <div className={css.phoneNext}>
                <Next show={show} isWaiting turn={turn} passUntil={null} />
              </div>
            </>
          ) : state === 'ADMITTED' && place?.passExpiresAt ? (
            <>
              <Big ref={title} title="It is your turn">
                Hold your seats by{' '}
                <strong>
                  <LocalTime at={place.passExpiresAt} />
                </strong>
                , or your pass expires.
                <span className={css.phoneOnly}> Choose {upTo} and we hold them together while you pay.</span>
              </Big>
              <div className={css.mainAction}>{action}</div>
              <figure className={css.countdown}>
                <figcaption>Time left on your pass</figcaption>
                <p role="timer" aria-label="Time left on your pass" data-last={passLeft < 60 || undefined}>
                  {clockFace(passLeft)}
                </p>
              </figure>
            </>
          ) : (
            <>
              <Big ref={title} {...titleOf(isClosed, state)}>
                {isClosed ? (
                  state === 'SALE_CLOSED' ? (
                    'It ended before it was your turn. You have not paid anything.'
                  ) : (
                    'Seats for this show cannot be bought any more.'
                  )
                ) : state === 'LEFT' ? (
                  'Your place has gone to the next person. You can join again at the end of the line.'
                ) : state === 'EXPIRED' ? (
                  'No seats were held with it in time. You can join again at the end of the line.'
                ) : (
                  <>
                    Many people want these seats, so {number(perMinute)} go in every minute. When it is your
                    turn, you choose {upTo}.
                  </>
                )}
              </Big>
              <div className={css.mainAction}>{action}</div>
            </>
          )}
          <p role="status" className={css.hidden}>
            {state === 'ADMITTED' && 'It is your turn. You can choose seats now.'}
          </p>
        </div>
      </Pane>
      {isAsking && isWaiting && place?.position && (
        <Dialog
          title="Leave the line?"
          text={`You are ${ordinal(place.position)} and go in ${
            wait < 60 ? 'within a minute' : `at about ${localTime(new Date(turn))}`
          }. If you leave, you lose this place and have to join again at the end.`}
          stay="Keep my place"
          go="Leave the line"
          isBusy={isBusy}
          onStay={() => {
            setIsAsking(false);
          }}
          onGo={() => void leave()}
        />
      )}
    </>
  );
}

function titleOf(isClosed: boolean, state: Place['state'] | null): { title: string } {
  if (isClosed) {
    return { title: 'The sale is over' };
  }
  switch (state) {
    case 'LEFT':
      return { title: 'You left the line' };
    case 'EXPIRED':
      return { title: 'Your pass expired' };
    default:
      return { title: 'Join the line' };
  }
}

interface NextProps {
  show: Show;
  isWaiting: boolean;
  turn: number;
  passUntil: string | null;
}

function Next({ show, isWaiting, turn, passUntil }: NextProps) {
  const minutes = show.holdSeconds % 60 === 0 ? `${show.holdSeconds / 60} min` : `${show.holdSeconds} s`;
  const seats = count(show.seatsPerCustomer, 'seat');
  return (
    <dl className={css.steps}>
      {isWaiting && (
        <>
          <dt className={css.now}>
            <LocalTime at={turn} />
          </dt>
          <dd>You can choose seats from this page. Keep it open.</dd>
        </>
      )}
      <dt>
        {passUntil || isWaiting ? (
          <LocalTime at={passUntil ?? turn + PASS_SECONDS * 1000} />
        ) : (
          `${PASS_SECONDS / 60} min`
        )}
      </dt>
      <dd>
        {passUntil || isWaiting
          ? 'Your pass expires if you hold no seats.'
          : 'You get a pass. It is good for this long.'}
      </dd>
      <dt>{minutes}</dt>
      <dd
        aria-label={`${duration(show.holdSeconds)}. Choose up to ${seats}. We hold them together while you pay.`}
      >
        Choose up to {seats}. We hold them together while you pay.
      </dd>
    </dl>
  );
}
