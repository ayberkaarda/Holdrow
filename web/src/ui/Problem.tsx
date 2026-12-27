import type { Problem as Cause } from '@/lib/problem';
import { talkAbout } from '@/lib/talk';
import { Alert } from './Alert';
import css from './Side.module.css';

/** Something did not work, but the page is still useful. */
export function Problem({ problem }: { problem: Cause | null }) {
  const talk = problem && talkAbout(problem);
  return (
    <div role="status">
      {talk && (
        <p className={css.problem}>
          <Alert />
          <span>
            <strong>{talk.head}.</strong> {talk.hint}
          </span>
        </p>
      )}
    </div>
  );
}
