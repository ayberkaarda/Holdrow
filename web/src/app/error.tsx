'use client';

import { Big } from '@/ui/Big';
import { Button } from '@/ui/Button';
import css from '@/ui/Trouble.module.css';

/** For mistakes of this shop. What the service answers is explained by the pages. */
export default function Failed({ reset }: { reset: () => void }) {
  return (
    <main className={css.alone}>
      <div className={css.trouble}>
        <Big title="Something went wrong" isLong>
          That is our mistake. Your seats and tickets are safe.
        </Big>
        <Button onClick={reset}>Try again</Button>
      </div>
    </main>
  );
}
