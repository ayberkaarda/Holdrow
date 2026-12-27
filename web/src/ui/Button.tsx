import Link from 'next/link';
import type { ComponentProps } from 'react';
import css from './Button.module.css';

type Kind = 'main' | 'quiet' | 'danger' | 'plain';

const classes = (kind: Kind, more?: string) => [css.button, css[kind], more].filter(Boolean).join(' ');

export function Button({ kind = 'main', className, ...props }: ComponentProps<'button'> & { kind?: Kind }) {
  return <button type="button" className={classes(kind, className)} {...props} />;
}

export function ButtonLink({
  kind = 'main',
  className,
  ...props
}: ComponentProps<typeof Link> & { kind?: Kind }) {
  return <Link className={classes(kind, className)} {...props} />;
}
