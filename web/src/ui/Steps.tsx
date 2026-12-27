import css from './Steps.module.css';

export interface Step {
  text: string;
  state: 'done' | 'now' | 'next';
}

const SEAT = 'M2 1H16A1 1 0 0 1 17 2V9A8 8 0 0 1 1 9V2A1 1 0 0 1 2 1Z';

/** How far something is that takes a while. */
export function Steps({ steps, label }: { steps: readonly Step[]; label: string }) {
  return (
    <ol className={css.steps} aria-label={label}>
      {steps.map(({ text, state }) => (
        <li key={text} data-state={state} aria-current={state === 'now' ? 'step' : undefined}>
          <svg viewBox="0 0 18 18" aria-hidden="true">
            <path d={SEAT} />
          </svg>
          <span>
            {text}
            {state === 'done' && <span className={css.hidden}>, done</span>}
          </span>
        </li>
      ))}
    </ol>
  );
}
