import { call, newShow } from './service';
import { expect, test } from './shop';

test('chooses and holds seats with the keyboard alone', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  const focused = page.locator('[data-seat]:focus');
  for (let i = 0; i < 12 && !(await focused.count()); i++) {
    await page.keyboard.press('Tab');
  }
  await expect(focused).toHaveAccessibleName('Row A seat 1, Front stalls, €96');
  await page.keyboard.press('ArrowRight');
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('End');
  await expect(focused).toHaveAccessibleName('Row B seat 24, Front stalls, €96');
  await page.keyboard.press('Space');
  await page.keyboard.press('ArrowLeft');
  await page.keyboard.press('Enter');
  await expect(shop.seat('B', 23)).toHaveAttribute('aria-pressed', 'true');
  await expect(shop.heading('2 seats chosen, not held yet')).toBeVisible();

  // One stop for all the seats.
  await page.keyboard.press('Tab');
  await expect(shop.button('Hold 2 seats')).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('timer')).toBeVisible();
  await expect(shop.heading(/^Your 2 seats are held/)).toBeFocused();

  await shop.link('Continue to payment').focus();
  await page.keyboard.press('Enter');
  await shop.button(/^Pay €/).focus();
  await page.keyboard.press('Enter');
  await expect(shop.heading('The seats are yours')).toBeFocused();
});

test('does not lose the focus when somebody takes the seat under it', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  await shop.seat('G', 12).focus();
  await call('POST', `/events/${show.id}/holds`, `${shop.name} rival`, { seats: ['G12'] });
  await expect(shop.seat('G', 12)).toHaveCount(0);
  await expect(page.locator('[data-seat]:focus')).toHaveCount(1);
});

test('keeps the focus in a dialog and gives it back', async ({ shop, page }) => {
  await shop.hold((await newShow()).id, 12);
  await shop.button(/^Release/).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('alertdialog').getByRole('button', { name: 'Keep my seat' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('alertdialog')).toHaveCount(0);
  await expect(shop.button(/^Release/)).toBeFocused();
});
