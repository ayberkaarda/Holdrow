import { call, newShow } from './service';
import { expect, test } from './shop';

test('buys two seats, and finds the tickets again', async ({ shop, page }) => {
  const show = await newShow();
  await shop.hold(show.id, 12, 13);
  await shop.link('Continue to payment').click();
  await expect(shop.heading('How do you want to pay?')).toBeVisible();
  await page.reload();
  await shop.pay('card_ok');
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible();
  await page.reload();
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible();

  await shop.link('See my tickets').click();
  await page.getByRole('link', { name: /Tevren, a test/ }).click();
  await expect(shop.heading('Row G, seats 12, 13')).toBeVisible();
  await page.goto(`/events/${show.id}/seats`);
  await expect(shop.heading('Choose up to 2 seats')).toBeVisible();
  await expect(shop.seat('G', 12)).toHaveCount(0);
});

test('keeps the seats when a card is declined, and takes another card', async ({ shop, page }) => {
  await shop.hold((await newShow()).id, 12, 13);
  await shop.link('Continue to payment').click();
  await shop.pay('card_declined');
  await expect(shop.heading('The card was declined')).toBeFocused();
  await expect(page.getByRole('timer')).toBeVisible();
  await page.reload();
  await expect(shop.heading('The card was declined')).toBeVisible();
  await shop.pay('card_ok');
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible();
});

test('follows a payment whose answer got lost', async ({ shop, page }) => {
  await shop.hold((await newShow()).id, 12);
  await shop.link('Continue to payment').click();
  await shop.pay('card_timeout');
  await expect(shop.heading('Paying €72')).toBeVisible();
  await page.reload();
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible({ timeout: 45_000 });
});

test('holds none of the seats if somebody else took one', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  // Without looking again, the map cannot know about the other customer.
  await page.route('**/availability', (route) => route.abort());
  for (const number of [12, 13, 14]) {
    await shop.seat('G', number).click();
  }
  await call('POST', `/events/${show.id}/holds`, `${shop.name} rival`, { seats: ['G14'] });
  await shop.button('Hold 3 seats').click();
  await expect(shop.heading('No seats were held')).toBeVisible();
  await expect(
    page.getByText('Someone else just took row G, seat 14. You can still hold the other 2.'),
  ).toBeVisible();
  await expect(shop.seat('G', 14)).toHaveCount(0);
  const { held } = await call<{ held: string[] }>('GET', `/events/${show.id}/availability`);
  expect(held).toEqual(['G14']);

  await shop.button('Hold 2 seats').click();
  await expect(page.getByRole('timer')).toBeVisible();
});

test('holds the seats once when the answer gets lost', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  let requests = 0;
  await page.route('**/holds', async (route) => {
    requests += 1;
    if (requests === 1) {
      await route.fetch();
      await route.abort();
    } else {
      await route.continue();
    }
  });
  await shop.seat('G', 12).click();
  await shop.button('Hold 1 seat').click();
  await expect(page.getByRole('timer')).toBeVisible();
  expect(requests).toBe(2);
});

test('never calls the own seats taken while the answer is slow', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  await page.route('**/holds', async (route) => {
    const response = await route.fetch();
    // Long enough for a look at the seats in between.
    await new Promise((resolve) => setTimeout(resolve, 6_000));
    await route.fulfill({ response });
  });
  await shop.seat('G', 12).click();
  await shop.button('Hold 1 seat').click();
  await page.waitForResponse('**/availability');
  await expect(shop.button('Holding 1 seat')).toBeVisible();
  await expect(page.getByText('Someone else just took')).toHaveCount(0);
  await expect(page.getByRole('timer')).toBeVisible();
});

test('finds the own hold when every answer got lost', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  await page.route('**/holds', async (route) => {
    await route.fetch();
    await route.abort();
  });
  await shop.seat('G', 12).click();
  await shop.button('Hold 1 seat').click();
  await expect(page.getByRole('timer')).toBeVisible({ timeout: 20_000 });
});

test('says so when other seats are held already', async ({ shop, page }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  await shop.seat('G', 12).click();
  await call('POST', `/events/${show.id}/holds`, shop.name, { seats: ['H1', 'H2'] });
  await shop.button('Hold 1 seat').click();
  await expect(shop.heading(/^Your 2 seats are held/)).toBeVisible();
  await expect(page.getByText('You held these before.')).toBeVisible();
});

test('shows what is true now after going back', async ({ shop, page }) => {
  await shop.hold((await newShow()).id, 12);
  await shop.link('Continue to payment').click();
  await expect(shop.heading('How do you want to pay?')).toBeVisible();
  await page.goBack();
  await expect(shop.heading(/^Your seat is held/)).toBeVisible();
  await shop.link('Continue to payment').click();
  await shop.pay('card_ok');
  await shop.link('See my tickets').click();
  await expect(shop.heading('My tickets')).toBeVisible();
  await page.goBack();
  await expect(shop.heading('The seat is yours')).toBeVisible();
  await expect(shop.button(/^Pay €/)).toHaveCount(0);
});

test('releases seats after asking', async ({ shop, page }) => {
  const show = await newShow();
  await shop.hold(show.id, 12, 13);
  await shop.button(/^Release/).click();
  const dialog = page.getByRole('alertdialog');
  await dialog.getByRole('button', { name: 'Keep my seats' }).click();
  await expect(page.getByRole('timer')).toBeVisible();
  await shop.button(/^Release/).click();
  await dialog.getByRole('button', { name: 'Release 2 seats' }).click();
  await expect(shop.heading('Seats released')).toBeFocused();
  await expect(page.getByRole('timer')).toHaveCount(0);
  const { held } = await call<{ held: string[] }>('GET', `/events/${show.id}/availability`);
  expect(held).toEqual([]);
});

test('says when the time ran out', async ({ shop }) => {
  await shop.hold((await newShow({ holdSeconds: 30 })).id, 12);
  await expect(shop.heading('Your time ran out')).toBeVisible({ timeout: 45_000 });
});

test('cancels tickets and gets the money back', async ({ shop, page }) => {
  await shop.hold((await newShow()).id, 12, 13);
  await shop.link('Continue to payment').click();
  await shop.pay('card_ok');
  await shop.link('See my tickets').click();
  await page.getByRole('link', { name: /Tevren, a test/ }).click();
  await shop.button('Cancel 2 tickets').click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Cancel 2 tickets' }).click();
  await expect(shop.heading('You got €144 back')).toBeVisible({ timeout: 30_000 });
});

test('waits in line, gets a pass and buys', async ({ shop, page }) => {
  const show = await newShow({ admittedPerMinute: 60 });
  await page.goto(`/events/${show.id}`);
  await shop.link('Sign in to join the line').click();
  await page.getByLabel('Your name').fill(shop.name);
  await page.getByRole('main').getByRole('button', { name: 'Sign in' }).click();
  await shop.button('Join the line').click();
  await expect(shop.heading('It is your turn')).toBeVisible({ timeout: 30_000 });
  await shop.link('Choose seats').click();
  await shop.seat('G', 12).click();
  await shop.button('Hold 1 seat').click();
  await shop.link('Continue to payment').click();
  await shop.pay('card_ok');
  await expect(shop.heading(/^The seats? (is|are) yours$/)).toBeVisible();
});

test('leaves the line after asking', async ({ shop, page }) => {
  const show = await newShow({ admittedPerMinute: 1 });
  for (const other of ['a', 'b', 'c']) {
    await call('POST', `/events/${show.id}/line`, `${shop.name} ${other}`);
  }
  await shop.signIn(`/events/${show.id}`);
  await shop.button('Join the line').click();
  await expect(shop.heading(/^You are \d(st|nd|rd|th)? ?in line|^You are next in line/)).toBeVisible();
  await shop.button('Leave the line').click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Leave the line' }).click();
  await expect(shop.heading('You left the line')).toBeVisible();
});

test('shows a show before its sale', async ({ shop, page }) => {
  const show = await newShow({ saleOpensAt: new Date(Date.now() + 86_400_000).toISOString() });
  await page.goto(`/events/${show.id}/seats`);
  await expect(shop.heading('The sale has not opened yet')).toBeVisible();
  await expect(shop.button('Not on sale yet')).toBeDisabled();
});
