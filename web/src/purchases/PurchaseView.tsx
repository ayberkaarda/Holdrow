'use client';

import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { Purchase, Seat } from '@/api/types';
import { api } from '@/lib/api';
import { persist, type Problem as Cause } from '@/lib/problem';
import { isUnderWay } from '@/lib/purchase';
import type { Show } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { count, money, places, placesInside, shortId } from '@/lib/words';
import { Lines, Sum, Total } from '@/seats/Lines';
import { Big } from '@/ui/Big';
import { Button, ButtonLink } from '@/ui/Button';
import column from '@/ui/Column.module.css';
import { Dialog } from '@/ui/Dialog';
import { LocalDay } from '@/ui/LocalTime';
import { Pane } from '@/ui/Pane';
import { Problem } from '@/ui/Problem';
import side from '@/ui/Side.module.css';
import { Steps } from '@/ui/Steps';
import css from './PurchaseView.module.css';
import { talkAboutPurchase } from './talk';
import { usePurchase } from './usePurchase';

interface Props {
  bar: ReactNode;
  show: Show;
  /** The seats that were bought, in the order of the hall. */
  seats: Seat[];
  start: Purchase;
  /** Whether the customer has just paid. Otherwise they came to look at their tickets. */
  isFresh?: boolean;
  /** Whether the button that led here is gone, so the focus has to go somewhere. */
  takesFocus?: boolean;
  /** Called when nothing was paid. */
  onFailed?: (purchase: Purchase) => void;
}

/** One purchase: on its way, with its tickets, or with the money coming back. */
export function PurchaseView({
  bar,
  show,
  seats,
  start,
  isFresh = false,
  takesFocus = false,
  onFailed,
}: Props) {
  const router = useRouter();
  const [isAsking, setIsAsking] = useState(false);
  const [isBusy, setIsBusy] = useState(false);
  const [refusal, setRefusal] = useState<Cause | null>(null);
  const title = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (takesFocus) {
      title.current?.focus();
    }
  }, [takesFocus]);
  const signIn = () => {
    router.push(signInAddress(isFresh ? `/checkout/${start.holdId}` : `/tickets/${start.id}`, 'again'));
  };
  const followed = usePurchase(start, signIn);
  const purchase = followed.purchase ?? start;

  const failed = useRef(onFailed);
  useEffect(() => {
    failed.current = onFailed;
  });
  useEffect(() => {
    if (purchase.state === 'FAILED') {
      failed.current?.(purchase);
    }
  }, [purchase]);

  const cancel = async () => {
    setIsBusy(true);
    const result = await persist(() => api.cancel(purchase.id));
    setIsBusy(false);
    setIsAsking(false);
    if (result.ok) {
      setRefusal(null);
      followed.follow(result.data);
      setTimeout(() => title.current?.focus());
    } else if (result.problem.code === 'unauthenticated') {
      signIn();
    } else {
      setRefusal(result.problem);
    }
  };

  const amount = money(purchase.totalMinor, purchase.currency);
  const amounts = new Map(show.categories.map((c) => [c.name, c.amountMinor]));
  const lines = seats.map((seat) => ({
    seat,
    price: money(amounts.get(seat.category) ?? 0, purchase.currency),
  }));
  const tickets = new Map(purchase.tickets.map((ticket) => [ticket.seat, ticket.id]));
  const words = talkAboutPurchase(purchase, amount);
  const isConfirmed = purchase.state === 'CONFIRMED';
  const canCancel = isConfirmed && !isFresh;
  const n = purchase.tickets.length;

  const paid = isConfirmed
    ? 'Paid'
    : purchase.state === 'FAILED'
      ? 'Not paid'
      : purchase.state === 'REFUNDED'
        ? 'Paid back'
        : purchase.state === 'REFUNDING'
          ? 'Being paid back'
          : 'Not paid yet';

  const order = (
    <div className={side.side}>
      <div className={side.head}>
        <h2 className={side.title}>{paid}</h2>
        <p className={side.text}>
          <LocalDay at={purchase.createdAt} />
        </p>
      </div>
      <Lines lines={lines} />
      <div className={side.end}>
        <Total text={amount} />
        <Sum lines={lines} total={amount} />
        <Problem problem={refusal ?? followed.problem} />
        <div className={side.buttons}>
          {canCancel ? (
            <Button
              kind="plain"
              className={side.second}
              onClick={() => {
                setIsAsking(true);
              }}
            >
              Cancel {count(n, 'ticket')}
            </Button>
          ) : isFresh && isConfirmed ? (
            <>
              <ButtonLink href="/tickets">See my tickets</ButtonLink>
              <ButtonLink kind="plain" className={side.second} href="/">
                Other shows
              </ButtonLink>
            </>
          ) : (
            !isUnderWay(purchase) && (
              <ButtonLink kind="quiet" href={isFresh ? `/events/${show.id}` : '/tickets'}>
                {isFresh ? 'Choose other seats' : 'All my tickets'}
              </ButtonLink>
            )
          )}
        </div>
      </div>
    </div>
  );

  return (
    <>
      <Pane bar={bar} show={show} side={order} sideLabel="Your order">
        <div className={column.column}>
          {isConfirmed ? (
            <Big ref={title} title={isFresh ? words.title : places(seats)} isLong={!isFresh}>
              {isFresh && `${places(seats)}. `}
              Doors open on {show.day} at {show.doors}.
            </Big>
          ) : (
            <Big ref={title} title={words.title} isLong>
              {words.text}
            </Big>
          )}
          {words.steps && <Steps steps={words.steps} label="How far it is" />}
          {isConfirmed && (
            <ul className={css.tickets} aria-label="Tickets">
              {seats.map((seat) => (
                <li key={seat.id}>
                  <span className={css.seat}>
                    Row {seat.row}, seat {seat.number}
                  </span>
                  <span className={css.category}>{seat.category}</span>
                  <span className={css.number}>
                    <span>Ticket</span> {shortId(tickets.get(seat.id) ?? '')}
                  </span>
                </li>
              ))}
            </ul>
          )}
          {canCancel && (
            <p className={css.note}>You can cancel until the doors open, and get all of the money back.</p>
          )}
          <p role="status" className={column.hidden}>
            {words.title}
          </p>
        </div>
      </Pane>
      {isAsking && (
        <Dialog
          title={n === 1 ? 'Cancel your ticket?' : `Cancel your ${n} tickets?`}
          text={`${n === 1 ? 'It stops' : 'They stop'} being valid at once, and ${placesInside(seats)} ${
            n === 1 ? 'goes' : 'go'
          } back on sale. You get ${amount} back.`}
          stay={n === 1 ? 'Keep my ticket' : 'Keep my tickets'}
          go={`Cancel ${count(n, 'ticket')}`}
          isBusy={isBusy}
          onStay={() => {
            setIsAsking(false);
          }}
          onGo={() => void cancel()}
        />
      )}
    </>
  );
}
