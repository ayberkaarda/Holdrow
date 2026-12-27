import css from './Legend.module.css';

/** What the marks in the hall mean. */
export function Legend({ isStale }: { isStale: boolean }) {
  return (
    <div className={css.legend}>
      <p className={css.marks} data-stale={isStale || undefined}>
        <span>
          <svg viewBox="0 0 13 13" className={css.seat} aria-hidden="true">
            <path
              d="M1.5 0H11.5A1.5 1.5 0 0 1 13 1.5V6.5A6.5 6.5 0 0 1 0 6.5V1.5A1.5 1.5 0 0 1 1.5 0Z"
              fill="var(--seat)"
            />
          </svg>
          Available
        </span>
        <span>
          <svg viewBox="0 0 13 13" className={css.seat} aria-hidden="true">
            <path
              d="M2 0.7H11A1.3 1.3 0 0 1 12.3 2V6.5A5.8 5.8 0 0 1 0.7 6.5V2A1.3 1.3 0 0 1 2 0.7Z"
              fill="none"
              stroke="#6e868a"
              strokeWidth="1.3"
            />
          </svg>
          <span className={css.short}>Held by others</span>
          <span className={css.long}>Held by someone else</span>
        </span>
        <span>
          <svg viewBox="0 0 7 13" className={css.dot} aria-hidden="true">
            <circle cx="3.5" cy="6.5" r="2.5" fill="#9fb1b4" />
          </svg>
          Sold
        </span>
        <span>
          <svg viewBox="0 0 26 17" className={css.own} aria-hidden="true">
            <rect width="26" height="17" rx="8.5" fill="var(--turquoise)" />
            <path
              d="M6.5 4H11.5V9.5A2.5 2.5 0 0 1 6.5 9.5ZM14.5 4H19.5V9.5A2.5 2.5 0 0 1 14.5 9.5Z"
              fill="var(--ink)"
            />
          </svg>
          Yours<span className={css.long}>, held together</span>
        </span>
      </p>
      <p role="status" className={css.stale}>
        {isStale && 'This map is not up to date. We keep trying.'}
      </p>
    </div>
  );
}
