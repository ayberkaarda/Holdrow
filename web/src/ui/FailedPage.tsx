import type { Problem } from '@/lib/problem';
import { Page } from './Page';
import { Trouble } from './Trouble';

export function FailedPage({ problem }: { problem: Problem }) {
  return (
    <Page>
      <Trouble problem={problem} />
    </Page>
  );
}
