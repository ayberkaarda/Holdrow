import { newShow } from './service';
import { expect, test } from './shop';

test('buys on a phone: the whole hall, closer, a seat, the ticket', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  // Seats of the whole hall are too small for a finger.
  await expect(page.locator('[data-seat]')).toHaveCount(0);
  await page.getByRole('img', { name: /^Seat map/ }).tap();
  await expect(shop.button('Whole hall')).toBeVisible();

  const box = await shop.seat('G', 15).boundingBox();
  expect(Math.min(box?.width ?? 0, box?.height ?? 0)).toBeGreaterThanOrEqual(40);
  await shop.seat('G', 15).tap();
  await shop.seat('G', 16).tap();
  await shop.button('Whole hall').tap();
  await expect(page.getByText('Row G, seats 15, 16').filter({ visible: true })).toBeVisible();
  await shop.button('Hold 2 seats').tap();
  await shop.link('Continue to payment').tap();
  await shop.pay('card_ok');
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible();
});

test('moves the map with a finger without choosing a seat', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  await page.getByRole('button', { name: /^Stalls/ }).tap();
  const seat = shop.seat('G', 15);
  await expect(seat).toBeVisible();
  // Until the map has come to rest.
  let before = await seat.boundingBox();
  await expect(async () => {
    const now = await seat.boundingBox();
    const isStill = now?.x === before?.x && now?.y === before?.y;
    before = now;
    expect(isStill).toBe(true);
  }).toPass();

  const finger = await page.context().newCDPSession(page);
  const touch = (type: 'touchStart' | 'touchMove' | 'touchEnd', x: number) =>
    finger.send('Input.dispatchTouchEvent', {
      type,
      touchPoints: type === 'touchEnd' ? [] : [{ x, y: 330 }],
    });
  await touch('touchStart', 250);
  for (let x = 240; x >= 150; x -= 10) {
    await touch('touchMove', x);
  }
  await touch('touchEnd', 150);
  await expect.poll(async () => (await seat.boundingBox())?.x).toBeLessThan((before?.x ?? 0) - 60);
  await expect(page.locator('[data-seat][aria-pressed="true"]')).toHaveCount(0);
});
