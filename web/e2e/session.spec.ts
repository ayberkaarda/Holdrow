import { newShow } from './service';
import { expect, test } from './shop';

const HOLD = '/api/v1/holds/01a2b5cf-3951-7f00-9347-8658a0c437f4';

test('scripts in the browser cannot see the token', async ({ shop, page, context }) => {
  await shop.signIn('/tickets');
  const [cookie] = await context.cookies();
  expect(cookie).toMatchObject({ httpOnly: true, sameSite: 'Lax' });
  expect(await page.evaluate(() => document.cookie)).toBe('');
  expect(await page.content()).not.toContain(cookie?.value);
});

test('other sites cannot act for a customer', async ({ shop, page, baseURL }) => {
  await shop.signIn();
  for (const [headers, status] of [
    [{ origin: 'https://example.com' }, 403],
    [{ 'sec-fetch-site': 'cross-site', origin: baseURL ?? '' }, 403],
    [{}, 403],
    [{ origin: baseURL ?? '' }, 404],
  ] as const) {
    const answer = await page.request.delete(HOLD, { headers });
    expect(answer.status(), JSON.stringify(headers)).toBe(status);
  }
  const out = await page.request.post('/api/session/end', { headers: { origin: 'https://example.com' } });
  expect(out.status()).toBe(403);
});

test('only the paths of the shop lead to the service', async ({ page, baseURL }) => {
  for (const path of ['venues', 'payment-callbacks', 'events']) {
    const answer = await page.request.post(`/api/v1/${path}`, {
      headers: { origin: baseURL ?? '' },
      data: {},
    });
    expect(answer.status()).toBe(404);
  }
  expect((await page.request.get('/api/v1/..%2Factuator%2Fhealth')).status()).toBe(404);
});

test('asks to sign in again when the session is over', async ({ shop, page, context }) => {
  const show = await newShow();
  await shop.signIn(`/events/${show.id}/seats`);
  await shop.seat('G', 12).click();
  await context.clearCookies();
  await shop.button('Hold 1 seat').click();
  await expect(page.getByText('Your session ran out')).toBeVisible();
  await page.getByLabel('Your name').fill(shop.name);
  await page.getByRole('main').getByRole('button', { name: 'Sign in' }).click();
  // The seat is still chosen.
  await shop.button('Hold 1 seat').click();
  await expect(page.getByRole('timer')).toBeVisible();
});

test('goes on after signing in in another tab', async ({ shop, page, context }) => {
  const show = await newShow();
  await page.goto(`/events/${show.id}/seats`);
  await shop.seat('G', 12).click();
  const other = await context.newPage();
  await other.goto('/sign-in');
  await other.getByLabel('Your name').fill(shop.name);
  await other.getByRole('main').getByRole('button', { name: 'Sign in' }).click();
  await other.waitForURL('**/');
  await shop.button('Hold 1 seat').click();
  await expect(shop.link(shop.name)).toBeVisible();
  await shop.button('Hold 1 seat').click();
  await expect(page.getByRole('timer')).toBeVisible();
});

test('signs out', async ({ shop, page }) => {
  await shop.signIn();
  await page.getByRole('link', { name: shop.name }).click();
  await shop.button('Sign out').click();
  await expect(page.getByRole('link', { name: 'Sign in' })).toBeVisible();
  await page.goto('/tickets');
  await expect(page).toHaveURL(/sign-in\?next=%2Ftickets/);
});

test('sends nothing to other servers', async ({ page, baseURL }) => {
  const others: string[] = [];
  page.on('request', (request) => {
    if (!request.url().startsWith(baseURL ?? '') && !request.url().startsWith('data:')) {
      others.push(request.url());
    }
  });
  await page.goto('/', { waitUntil: 'networkidle' });
  expect(others).toEqual([]);
});
