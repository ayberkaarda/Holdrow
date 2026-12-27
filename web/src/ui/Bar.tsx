import Link from 'next/link';
import { session } from '@/server/session';
import css from './Bar.module.css';
import { Logo } from './Logo';

/** The logo and the ways to the other pages. */
export async function Bar() {
  const customer = await session();
  return (
    <div className={css.bar}>
      <Link href="/" className={css.home} aria-label="Holdrow, all shows">
        <Logo />
      </Link>
      <nav className={css.links} aria-label="Shop">
        <Link href="/tickets">My tickets</Link>
        {customer ? (
          <Link href="/sign-in" className={css.name} title={customer.name}>
            <span className={css.hidden}>Signed in as </span>
            {customer.name}
          </Link>
        ) : (
          <Link href="/sign-in">Sign in</Link>
        )}
      </nav>
    </div>
  );
}
