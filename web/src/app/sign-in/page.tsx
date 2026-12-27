import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { localPath, type SignInNote } from '@/lib/sign-in';
import { session } from '@/server/session';
import { Alert } from '@/ui/Alert';
import { Big } from '@/ui/Big';
import { Button } from '@/ui/Button';
import { Page } from '@/ui/Page';
import css from './sign-in.module.css';

export const metadata: Metadata = { title: 'Sign in' };

const NOTES: Record<SignInNote, string> = {
  name: 'Please type a name of at most 60 characters.',
  away: 'Signing in does not work right now. Please try again in a moment.',
  again: 'Your session ran out. Sign in again to go on where you were.',
};

interface Props {
  searchParams: Promise<{ next?: string | string[]; note?: string | string[] }>;
}

/** Works as an ordinary form, also before any script runs. */
export default async function SignIn({ searchParams }: Props) {
  const { next, note } = await searchParams;
  const customer = await session();
  const words = typeof note === 'string' && note in NOTES ? NOTES[note as SignInNote] : null;
  const isAgain = note === 'again';
  if (customer && !isAgain && typeof next === 'string') {
    // They signed in in another tab, and want to go on here.
    redirect(localPath(next));
  }
  return (
    <Page>
      {customer && !isAgain ? (
        <>
          <Big title={customer.name} isLong>
            You are signed in with this name.
          </Big>
          <form method="post" action="/api/session/end">
            <Button type="submit" kind="quiet" className={css.out}>
              Sign out
            </Button>
          </form>
        </>
      ) : (
        <>
          <Big title="Sign in" isLong>
            This shop is a demonstration. Any name will do, and there is no password.
          </Big>
          <form method="post" action="/api/session" className={css.form}>
            {words && (
              <p role="status" className={css.note}>
                <Alert className={css.alert} />
                {words}
              </p>
            )}
            <input type="hidden" name="next" value={localPath(typeof next === 'string' ? next : null)} />
            <label htmlFor="name">Your name</label>
            <input
              id="name"
              name="name"
              required
              maxLength={60}
              autoComplete="nickname"
              autoCapitalize="words"
              spellCheck={false}
              aria-describedby="name-hint"
            />
            <p id="name-hint" className={css.hint}>
              Whoever types the same name sees the same tickets.
            </p>
            <Button type="submit">Sign in</Button>
          </form>
        </>
      )}
    </Page>
  );
}
