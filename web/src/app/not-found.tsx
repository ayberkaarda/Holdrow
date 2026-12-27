import type { Metadata } from 'next';
import { Big } from '@/ui/Big';
import { ButtonLink } from '@/ui/Button';
import { Page } from '@/ui/Page';

export const metadata: Metadata = { title: 'Not found' };

export default function NotFound() {
  return (
    <Page>
      <Big title="There is nothing here" isLong>
        The address may be wrong, the show may be over, or the page belongs to another customer.
      </Big>
      <div>
        <ButtonLink href="/">See the shows</ButtonLink>
      </div>
    </Page>
  );
}
