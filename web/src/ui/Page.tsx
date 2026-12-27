import type { ReactNode } from 'react';
import { Bar } from './Bar';
import css from './Page.module.css';

/** Pages that are not about one show. */
export function Page({ children }: { children: ReactNode }) {
  return (
    <div className={css.page}>
      <header className={css.top}>
        <Bar />
      </header>
      <main className={css.main}>{children}</main>
    </div>
  );
}
