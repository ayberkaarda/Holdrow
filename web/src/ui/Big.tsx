import type { ReactNode, Ref } from 'react';
import css from './Big.module.css';

interface Props {
  ref?: Ref<HTMLHeadingElement>;
  title: string;
  /** Smaller, for a title that can be long. */
  isLong?: boolean;
  children?: ReactNode;
}

/** The one thing that a page has to say. */
export function Big({ ref, title, isLong = false, children }: Props) {
  return (
    <div className={css.big}>
      <h1 ref={ref} tabIndex={-1} className={css.title} data-long={isLong || undefined}>
        {title}
      </h1>
      {children && <div className={css.text}>{children}</div>}
    </div>
  );
}
