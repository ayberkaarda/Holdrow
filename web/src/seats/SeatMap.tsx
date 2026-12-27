'use client';

import {
  Fragment,
  memo,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type Ref,
} from 'react';
import type { Seat } from '@/api/types';
import { useIsWide } from '@/ui/wide';
import { Camera, NEAR } from './camera';
import { chainPath, dotPath, seatAfterKey, seatPath, type Hall } from './hall';
import css from './SeatMap.module.css';

export interface MapHandle {
  /** Goes to the seats around a point. */
  zoom: (point: { x: number; y: number }) => void;
}

interface Props {
  ref: Ref<MapHandle>;
  hall: Hall;
  venue: string;
  isHeld: boolean;
  /** Chosen or held by the customer, in the order of the hall. */
  mine: Seat[];
  lost: ReadonlySet<string>;
  held: ReadonlySet<string>;
  sold: ReadonlySet<string>;
  /** The price of a category, ready to show. */
  prices: ReadonlyMap<string, string>;
  /** Categories without a free seat. */
  empty: ReadonlySet<string>;
  canChoose: boolean;
  isNear: boolean;
  onNear: (near: boolean) => void;
  onToggle: (seat: string) => void;
}

const join = (seats: readonly Seat[], path: (seat: Seat) => string) => seats.map(path).join('');

export const SeatMap = memo(function SeatMap({ ref, hall, venue, mine, lost, held, sold, ...props }: Props) {
  const { isHeld, isNear, onNear, prices, empty, canChoose, onToggle } = props;
  const isWide = useIsWide();
  const frame = useRef<HTMLDivElement>(null);
  const layer = useRef<HTMLDivElement>(null);
  const lens = useRef<SVGRectElement>(null);
  const camera = useRef<Camera>(null);
  const { box } = hall;

  const seats = useMemo(() => {
    const own = new Set(mine);
    const others = hall.seats.filter((seat) => !own.has(seat));
    const free = others.filter((seat) => !held.has(seat.id) && !sold.has(seat.id));
    return {
      free,
      paths: {
        free: join(free, (seat) => seatPath(seat, 19, 18.5, 2.5, 7.5)),
        held: join(
          others.filter((seat) => held.has(seat.id) && !lost.has(seat.id)),
          (seat) => seatPath(seat, 17, 16.5, 2.5, 6.5),
        ),
        sold: join(
          others.filter((seat) => sold.has(seat.id) && !lost.has(seat.id)),
          (seat) => dotPath(seat, 3),
        ),
        lost: join(
          others.filter((seat) => lost.has(seat.id)),
          (seat) => seatPath(seat, 23, 23, 4, 9.5),
        ),
      },
    };
  }, [hall, mine, lost, held, sold]);

  const goNear = useRef(onNear);
  useEffect(() => {
    goNear.current = onNear;
  });

  useEffect(() => {
    if (isWide !== false || !frame.current || !layer.current) {
      return;
    }
    const made = new Camera(frame.current, layer.current, box, (near, point) => {
      made.go(near, point);
      goNear.current(near);
    });
    camera.current = made;
    return () => {
      made.stop();
      camera.current = null;
      goNear.current(false);
    };
  }, [isWide, box]);

  useEffect(() => {
    if (camera.current) {
      camera.current.lens = lens.current;
    }
  });

  useImperativeHandle(ref, () => ({
    zoom: (point) => {
      camera.current?.go(true, point);
      onNear(true);
    },
  }));

  const mineRing = isHeld ? '' : join(mine, (seat) => seatPath(seat, 25.6, 27, 5.5, 11));
  const minePath = join(mine, (seat) =>
    isHeld ? seatPath(seat, 20, 20, 3, 8) : seatPath(seat, 21, 21, 3.5, 8.5),
  );
  const chain = isHeld ? chainPath(mine) : '';
  const ownText = mine.length
    ? `, and ${mine.length} ${mine.length === 1 ? 'is' : 'are'} ${isHeld ? 'held for you' : 'chosen by you'}.`
    : '.';
  const label = `Seat map of ${venue}, stage at the top. ${seats.free.length} of ${hall.seats.length} seats are available${ownText}`;

  return (
    <div ref={frame} className={css.frame} data-near={isNear || undefined}>
      <div ref={layer} className={css.layer}>
        <svg
          viewBox={`${box.x} ${box.y} ${box.width} ${box.height}`}
          className={css.map}
          role="img"
          aria-label={label}
        >
          <path d={hall.stage.path} className={css.stage} />
          <path d={hall.floor} className={css.floor} />
          <path d={isHeld ? chain : ''} className={css.glow} />
          <path d={chain} className={css.band} />
          <path d={seats.paths.sold} className={css.sold} />
          <path d={seats.paths.held} className={css.held} />
          <path d={seats.paths.free} className={css.free} />
          <path d={seats.paths.lost} className={css.lost} />
          <path d={mineRing} className={css.ring} />
          <path d={minePath} className={isHeld ? css.own : css.chosen} />
          <g className={css.names}>
            <text x={hall.stage.x} y={hall.stage.y} className={css.onStage}>
              Stage
            </text>
            {hall.areas.map((area) => {
              const price = empty.has(area.category) ? null : prices.get(area.category);
              return area.isAlongWall ? (
                <Fragment key={`${area.x} ${area.y}`}>
                  <text x={area.x} y={area.y - 20} className={css.wallName}>
                    {shortened(area.category)}
                  </text>
                  <text x={area.x} y={area.y}>
                    {price ?? (
                      <>
                        None<tspan className={css.left}> left</tspan>
                      </>
                    )}
                  </text>
                </Fragment>
              ) : (
                <text key={`${area.x} ${area.y}`} x={area.x} y={area.y}>
                  {area.category}
                  {price ? ` ${price}` : ', none left'}
                </text>
              );
            })}
          </g>
          <g className={css.letters}>
            {hall.letters.map((letter) => (
              <text key={`${letter.x} ${letter.y}`} x={letter.x} y={letter.y}>
                {letter.text}
              </text>
            ))}
          </g>
          {isNear && (
            <g className={css.numbers}>
              {seats.free.map((seat) => (
                <text key={seat.id} x={seat.x} y={seat.y + 3}>
                  {seat.number}
                </text>
              ))}
            </g>
          )}
          <g className={css.ownNumbers}>
            {mine.map((seat) => (
              <text key={seat.id} x={seat.x} y={seat.y + 4}>
                {seat.number}
              </text>
            ))}
          </g>
        </svg>
        {canChoose && (isWide || isNear) && (
          <Spots
            hall={hall}
            seats={hall.seats.filter(
              (seat) => mine.includes(seat) || (!held.has(seat.id) && !sold.has(seat.id)),
            )}
            mine={mine}
            prices={prices}
            onToggle={onToggle}
            onFocus={(seat) => camera.current?.show(seat)}
          />
        )}
      </div>
      {isNear && (
        <>
          <button
            type="button"
            className={css.back}
            onClick={() => {
              camera.current?.go(false, hall.box);
              onNear(false);
            }}
          >
            <svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true">
              <path d="M11 3.5L5.5 9L11 14.5" />
            </svg>
            Whole hall
          </button>
          <div className={css.where}>
            <svg
              viewBox={`${box.x + 15} ${box.y + 8} ${box.width - 30} ${box.height - 12}`}
              role="img"
              aria-label="Where this part is in the hall"
            >
              <path d={hall.stage.path} className={css.stage} />
              <path d={hall.floor} className={css.whereFloor} />
              <path d={seats.paths.free} className={css.whereFree} />
              <path d={minePath} className={css.whereOwn} />
              <rect
                ref={lens}
                x={box.x}
                y={box.y}
                width={360 / NEAR}
                height={300 / NEAR}
                rx="24"
                className={css.lens}
              />
            </svg>
          </div>
        </>
      )}
    </div>
  );
});

/** Along a wall there is room for about 15 letters. */
function shortened(name: string): string {
  return name.length > 16 ? `${name.slice(0, 14).trimEnd()}…` : name;
}

interface SpotProps {
  hall: Hall;
  seats: Seat[];
  mine: Seat[];
  prices: ReadonlyMap<string, string>;
  onToggle: (seat: string) => void;
  onFocus: (seat: Seat) => void;
}

/**
 * A button over each seat that can be chosen. Hundreds of them would be hundreds of stops for the Tab key, so only one
 * is, and the arrow keys lead to the others.
 */
function Spots({ hall, seats, mine, prices, onToggle, onFocus }: SpotProps) {
  const [last, setLast] = useState<string | null>(null);
  const group = useRef<HTMLDivElement>(null);
  const hasFocus = useRef(false);
  const stop = seats.find((seat) => seat.id === last) ?? mine[0] ?? seats[0];

  // The seat with the focus may be taken by somebody else. Then its button is gone, and the focus with it.
  useEffect(() => {
    if (hasFocus.current && document.activeElement === document.body) {
      group.current?.querySelector<HTMLElement>('[tabindex="0"]')?.focus({ preventScroll: true });
    }
  }, [seats]);

  const keys = (e: KeyboardEvent) => {
    const next = stop && seatAfterKey(e.key, stop, seats);
    if (next) {
      e.preventDefault();
      group.current?.querySelector<HTMLElement>(`[data-seat="${next.id}"]`)?.focus({ preventScroll: true });
    }
  };

  return (
    <div
      ref={group}
      role="group"
      aria-label="Seats to choose from. The arrow keys lead from seat to seat."
      onKeyDown={keys}
      onBlur={(e) => {
        hasFocus.current = !e.currentTarget.contains(e.target) || e.currentTarget.contains(e.relatedTarget);
      }}
    >
      {seats.map((seat) => (
        <button
          key={seat.id}
          type="button"
          className={css.spot}
          data-seat={seat.id}
          tabIndex={seat === stop ? 0 : -1}
          aria-pressed={mine.includes(seat)}
          aria-label={`Row ${seat.row} seat ${seat.number}, ${seat.category}, ${prices.get(seat.category) ?? ''}`}
          style={{
            left: `${((seat.x - hall.box.x) / hall.box.width) * 100}%`,
            top: `${((seat.y - hall.box.y) / hall.box.height) * 100}%`,
          }}
          onFocus={() => {
            hasFocus.current = true;
            setLast(seat.id);
            onFocus(seat);
          }}
          onClick={() => {
            onToggle(seat.id);
          }}
        />
      ))}
    </div>
  );
}
