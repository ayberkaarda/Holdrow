'use client';

import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { Hold, Purchase, Seat } from '@/api/types';
import { api } from '@/lib/api';
import { persist, type Problem as Cause } from '@/lib/problem';
import { purchaseOf, stageOf } from '@/lib/purchase';
import type { Show } from '@/lib/show';
import { signInAddress } from '@/lib/sign-in';
import { money, places } from '@/lib/words';
import { PurchaseView } from '@/purchases/PurchaseView';
import { Held } from '@/seats/Held';
import { Lines, Sum, Total } from '@/seats/Lines';
import { Alert } from '@/ui/Alert';
import { Big } from '@/ui/Big';
import { Button, ButtonLink } from '@/ui/Button';
import column from '@/ui/Column.module.css';
import { Pane } from '@/ui/Pane';
import { Problem } from '@/ui/Problem';
import side from '@/ui/Side.module.css';
import { CARDS, type Method } from './cards';
import css from './Checkout.module.css';

interface Props {
  bar: ReactNode;
  show: Show;
  /** The held seats, in the order of the hall. */
  seats: Seat[];
  start: { hold: Hold; purchase: Purchase | null };
}

/** From held seats to tickets. What is shown follows from the hold and its last payment, so every reload comes back here. */
export function Checkout({ bar, show, seats, start }: Props) {
  const router = useRouter();
  const [hold, setHold] = useState(start.hold);
  const [purchase, setPurchase] = useState(start.purchase);
  const [method, setMethod] = useState<Method>('card_ok');
  const [isBusy, setIsBusy] = useState(false);
  const [hasPaid, setHasPaid] = useState(false);
  const [problem, setProblem] = useState<Cause | null>(null);
  const [isOver, setIsOver] = useState(Date.parse(start.hold.expiresAt) <= Date.parse(start.hold.now));
  const title = useRef<HTMLHeadingElement>(null);

  const here = `/checkout/${hold.id}`;
  const amount = money(hold.totalMinor, hold.currency);
  const stage = stageOf(hold, purchase, isOver);

  /** After a payment that failed, this page comes back and says so. */
  const lastStage = useRef(stage);
  useEffect(() => {
    if (lastStage.current === 'follow' && stage !== 'follow') {
      title.current?.focus();
    }
    lastStage.current = stage;
  }, [stage]);

  /** What the service knows now, for example after another tab paid or released. */
  const lookAgain = async () => {
    const [now, list] = await Promise.all([persist(() => api.findHold(hold.id)), persist(api.purchases)]);
    if (now.ok) {
      setHold(now.data);
      setIsOver(Date.parse(now.data.expiresAt) <= Date.parse(now.data.now));
    }
    if (list.ok) {
      setPurchase(purchaseOf(hold.id, list.data.items));
    }
    return now.ok;
  };

  const pay = async () => {
    setIsBusy(true);
    setProblem(null);
    const result = await persist(() => api.pay(hold.id, method));
    if (result.ok) {
      setHasPaid(true);
      setPurchase(result.data);
      // It says if the card was declined at once. Otherwise the next view takes the focus.
      title.current?.focus();
    } else if (result.problem.code === 'unauthenticated') {
      router.push(signInAddress(here, 'again'));
    } else {
      if (result.problem.code === 'hold_ended') {
        await lookAgain();
      }
      setProblem(result.problem);
    }
    setIsBusy(false);
  };

  if (stage === 'follow' && purchase) {
    return (
      <PurchaseView
        key={purchase.id}
        bar={bar}
        show={show}
        seats={seats}
        start={purchase}
        isFresh
        takesFocus={hasPaid}
        onFailed={(failed) => {
          void lookAgain().then(() => {
            setPurchase(failed);
          });
        }}
      />
    );
  }

  const prices = new Map(hold.seats.map((seat) => [seat.id, money(seat.amountMinor, hold.currency)]));
  const lines = seats.map((seat) => ({ seat, price: prices.get(seat.id) ?? '' }));
  const isDeclined = purchase?.reason === 'DECLINED';

  if (stage === 'over') {
    const isLate = purchase?.reason === 'TIME_IS_OVER';
    return (
      <Pane
        bar={bar}
        show={show}
        sideLabel="Your order"
        side={
          <div className={side.side}>
            <div className={side.head}>
              <h2 className={side.title}>Not paid</h2>
              <p className={side.text}>These seats are not yours any more.</p>
            </div>
            <Lines lines={lines} />
            <div className={side.end}>
              <Total text={amount} />
              <div className={side.buttons}>
                <ButtonLink href={`/events/${show.id}`}>Choose seats again</ButtonLink>
              </div>
            </div>
          </div>
        }
      >
        <div className={column.column}>
          <Big
            ref={title}
            title={hold.state === 'RELEASED' ? 'You released these seats' : 'Your time ran out'}
            isLong
          >
            {isLate
              ? 'We did not know in time whether the payment worked, so it was stopped. You have not paid anything.'
              : `${places(seats)} ${seats.length === 1 ? 'is' : 'are'} on sale again. You have not paid anything.`}
          </Big>
        </div>
      </Pane>
    );
  }

  return (
    <Pane
      bar={bar}
      show={show}
      sideLabel="Your order"
      side={
        <div className={side.side}>
          <div className={side.head} data-timer>
            <Held
              hold={hold}
              first={start.hold.now}
              onOver={() => {
                if (!isBusy) {
                  setIsOver(true);
                  void lookAgain();
                }
              }}
            />
          </div>
          <Lines lines={lines} />
          <div className={side.end}>
            <Total text={amount} />
            <Sum lines={lines} total={amount} />
            <Problem problem={problem} />
            <div className={side.buttons}>
              <Button disabled={isBusy} onClick={() => void pay()}>
                {isBusy ? `Paying ${amount}` : `Pay ${amount}`}
              </Button>
              <ButtonLink kind="plain" className={side.second} href={`/events/${show.id}/seats`}>
                <span className={css.short}>Back</span>
                <span className={css.long}>Back to the seats</span>
              </ButtonLink>
            </div>
          </div>
        </div>
      }
    >
      <div className={column.column}>
        <div role="status">
          {isDeclined ? (
            <Big ref={title} title="The card was declined" isLong>
              <span className={css.declined}>
                <Alert className={css.alert} />
                <span>You have not paid anything, and your seats are still held. Try another card.</span>
              </span>
            </Big>
          ) : (
            <Big ref={title} title="How do you want to pay?" isLong>
              No money moves in this demonstration. Each test card shows what can happen.
            </Big>
          )}
        </div>
        <fieldset className={css.cards} disabled={isBusy}>
          <legend className={column.hidden}>Test cards</legend>
          {CARDS.map((card) => (
            <label key={card.method}>
              <input
                type="radio"
                name="card"
                value={card.method}
                checked={method === card.method}
                onChange={() => {
                  setMethod(card.method);
                }}
              />
              <span className={css.card}>
                <strong>{card.name}</strong>
                <span>{card.text}</span>
              </span>
              <code>{card.method}</code>
            </label>
          ))}
        </fieldset>
      </div>
    </Pane>
  );
}
