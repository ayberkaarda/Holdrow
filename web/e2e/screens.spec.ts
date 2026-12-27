import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { newShow } from './service';
import { expect, test } from './shop';

async function check(page: Page) {
  // Colours are only right when nothing fades in any more.
  await page.evaluate(() =>
    Promise.all(
      document
        .getAnimations()
        .filter((animation) => animation.effect?.getTiming().iterations !== Infinity)
        .map((animation) => animation.finished),
    ),
  );
  await expect(page.getByRole('heading', { level: 1 })).toHaveCount(1);
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'])
    .analyze();
  expect(violations.map((v) => `${v.id}: ${v.nodes.map((node) => node.html).join(' ')}`)).toEqual([]);
  // Nothing sticks out at the side.
  expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
}

test('the screens of a purchase are accessible', async ({ shop, page }) => {
  const show = await newShow();
  await page.goto('/');
  await check(page);
  await page.goto('/sign-in');
  await check(page);
  await shop.signIn(`/events/${show.id}/seats`);
  await check(page);
  const zoom = page.getByRole('button', { name: /^Stalls/ });
  if (await zoom.isVisible()) {
    await zoom.click();
  }
  const seat = page.locator('[data-seat^="G"]').first();
  await seat.focus();
  await page.keyboard.press('Space');
  await check(page);
  await shop.button('Hold 1 seat').click();
  await expect(page.getByRole('timer')).toBeVisible();
  await check(page);
  await shop.button(/^Release/).click();
  await check(page);
  await page.keyboard.press('Escape');
  await shop.link('Continue to payment').click();
  await expect(shop.heading('How do you want to pay?')).toBeVisible();
  await check(page);
  await shop.pay('card_declined');
  await expect(shop.heading('The card was declined')).toBeVisible();
  await check(page);
  await shop.pay('card_ok');
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible();
  await check(page);
  await page.goto('/tickets');
  await check(page);
  await page
    .getByRole('link', { name: /Tevren, a test/ })
    .first()
    .click();
  await expect(shop.heading(/^Row G/)).toBeVisible();
  await check(page);
});

test('the waiting room and the page for nothing are accessible', async ({ shop, page }) => {
  const show = await newShow({ admittedPerMinute: 60 });
  await shop.signIn(`/events/${show.id}`);
  await check(page);
  await shop.button('Join the line').click();
  await expect(shop.heading('It is your turn')).toBeVisible({ timeout: 30_000 });
  await check(page);
  await page.goto('/nothing-here');
  await expect(shop.heading('There is nothing here')).toBeVisible();
  await check(page);
});
