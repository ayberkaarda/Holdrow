import { expect, test as base, type Page } from '@playwright/test';
import { newName } from './service';

/** What a customer does in several tests. */
export class Shop {
  constructor(
    readonly page: Page,
    readonly name: string,
  ) {}

  async signIn(next = '/') {
    await this.page.goto(`/sign-in?next=${encodeURIComponent(next)}`);
    await this.page.getByLabel('Your name').fill(this.name);
    await this.page.getByRole('main').getByRole('button', { name: 'Sign in' }).click();
    await this.page.waitForURL(`**${next}`);
  }

  seat(row: string, number: number) {
    return this.page.getByRole('button', { name: `Row ${row} seat ${number},` });
  }

  button(name: string | RegExp) {
    return this.page.getByRole('button', { name }).filter({ visible: true });
  }

  link(name: string | RegExp) {
    return this.page.getByRole('link', { name }).filter({ visible: true });
  }

  heading(name: string | RegExp) {
    return this.page.getByRole('heading', { name });
  }

  /** Chooses seats of row G and holds them. */
  async hold(event: string, ...numbers: number[]) {
    await this.signIn(`/events/${event}/seats`);
    for (const number of numbers) {
      await this.seat('G', number).click();
    }
    await this.button(/^Hold \d/).click();
    await expect(this.page.getByRole('timer')).toBeVisible();
  }

  async pay(card: string) {
    await this.page.locator(`input[value="${card}"]`).check();
    await this.button(/^Pay €/).click();
  }
}

/** A customer nobody knows yet. Errors in the console of the browser fail the test. */
export const test = base.extend<{ shop: Shop }>({
  shop: async ({ page }, run) => {
    const errors: string[] = [];
    page.on('pageerror', (error) => errors.push(String(error)));
    page.on('console', (message) => {
      // The browser reports each answer above 399 here, and some are part of a test.
      if (message.type() === 'error' && !message.text().startsWith('Failed to load resource')) {
        errors.push(message.text());
      }
    });
    await run(new Shop(page, newName()));
    expect(errors).toEqual([]);
  },
});

export { expect };
