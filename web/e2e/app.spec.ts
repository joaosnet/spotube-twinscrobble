import { expect, test, type Download, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { fakeApi } from '../tests/fixtures/api';

/** Every ListenBrainz / Last.fm request is answered by the shared fake API; nothing reaches the internet. */
async function mockApis(page: Page, calls: string[] = []) {
  for (const host of ['https://api.listenbrainz.org/**', 'https://ws.audioscrobbler.com/**']) {
    await page.route(host, async (route) => {
      const url = route.request().url();
      calls.push(url);
      const r = fakeApi(url);
      await route.fulfill({
        status: r.status,
        contentType: 'application/json',
        headers: { 'Access-Control-Allow-Origin': '*', ...(r.headers ?? {}) },
        body: r.status === 204 ? '' : JSON.stringify(r.body ?? {}),
      });
    });
  }
}

async function pngSize(download: Download) {
  const bytes = await readFile((await download.path())!);
  expect([...bytes.subarray(0, 8)]).toEqual([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  return { width: bytes.readUInt32BE(16), height: bytes.readUInt32BE(20) };
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('twin.lang', 'pt'));
});

test('Modo Demo: result and PNG card download', async ({ page }) => {
  const calls: string[] = [];
  await mockApis(page, calls);
  await page.goto('./');

  await page.getByRole('button', { name: 'Testar com dados de exemplo' }).click();
  await expect(page.getByText(/Modo demo/)).toBeVisible();
  await expect(page.getByTestId('core')).toHaveText('Caetano Veloso');

  const downloadPromise = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Baixar card em PNG' }).click();
  const download = await downloadPromise;
  expect(download.suggestedFilename()).toBe('gemeo-musical-gemeo_exemplo.png');
  expect(await pngSize(download)).toEqual({ width: 1080, height: 1350 });
  expect(calls).toEqual([]);
});

test('search through ListenBrainz finds the twin and exports the card', async ({ page }) => {
  const calls: string[] = [];
  await mockApis(page, calls);
  await page.goto('./');

  await page.getByLabel('Usuário do ListenBrainz').fill('voce');
  await page.getByRole('button', { name: 'Encontrar meu gêmeo' }).click();

  await expect(page.getByTestId('twin-card')).toContainText('@gemea');
  await expect(page.getByTestId('compatibility')).toHaveText(/^\d+%$/);
  await expect(page.getByTestId('core')).toHaveText('Caetano Veloso');
  await expect(page.getByTestId('outlier')).toHaveText('Hermeto Pascoal');
  await expect(page.getByTestId('gift')).toHaveText('Baby');
  await expect(page.getByRole('link', { name: 'Ver perfil no ListenBrainz' })).toHaveAttribute('href', 'https://listenbrainz.org/user/gemea/');
  expect(calls.some((u) => u.includes('/1/user/voce/similar-users'))).toBe(true);

  const downloadPromise = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Baixar card em PNG' }).click();
  expect(await pngSize(await downloadPromise)).toEqual({ width: 1080, height: 1350 });
});

test('invite link compares two Last.fm profiles', async ({ page }) => {
  await mockApis(page);
  await page.addInitScript(() => localStorage.setItem('twin.lastfmKey', 'test-key'));
  await page.goto('./?with=lfm:amiga');

  await expect(page.getByText('amiga te convidou para comparar o gosto musical.')).toBeVisible();
  await page.getByLabel('Usuário do Last.fm').fill('voce_lfm');
  await page.getByRole('button', { name: 'Comparar' }).click();

  await expect(page.getByTestId('twin-card')).toContainText('@amiga');
  await expect(page.getByTestId('gift')).toHaveText('Hyperballad');
  await expect(page.getByRole('link', { name: 'Ver perfil no Last.fm' })).toHaveAttribute('href', 'https://www.last.fm/user/amiga');
});

test('new account gets a helpful message', async ({ page }) => {
  await mockApis(page);
  await page.goto('./');
  await page.getByLabel('Usuário do ListenBrainz').fill('novato');
  await page.getByRole('button', { name: 'Encontrar meu gêmeo' }).click();
  await expect(page.getByRole('alert')).toContainText('dados de exemplo');
});

test('in the plugin tab, a new account reads the reason on the first screen', async ({ page }) => {
  await mockApis(page);
  // The size the frame gets on a 360x640 phone.
  await page.setViewportSize({ width: 326, height: 480 });
  await page.goto('./?lb=novato&lang=pt&embed=1');

  const alert = page.getByRole('alert');
  await expect(alert).toContainText('ainda não tem músicas no ListenBrainz');
  await expect(alert).toBeInViewport({ ratio: 1 });
  await expect(page.getByRole('button', { name: 'Testar com dados de exemplo' })).toBeInViewport({ ratio: 1 });
  await expect(page.getByLabel('Usuário do ListenBrainz')).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
});

test('in the plugin tab, the result starts at the top and leaves the focus alone', async ({ page }) => {
  await mockApis(page);
  await page.setViewportSize({ width: 326, height: 480 });
  await page.goto('./?lb=voce&lang=pt&embed=1');

  const card = page.getByTestId('twin-card');
  await expect(card).toContainText('@gemea');
  expect((await card.boundingBox())!.y).toBeLessThan(120);
  expect(await page.evaluate(() => document.activeElement === document.body)).toBe(true);
  await expect(page.getByRole('complementary')).toHaveCount(0);
  await expect(page.getByRole('contentinfo').getByRole('link', { name: 'spotube-twinscrobble' })).toBeVisible();
});

test('layout does not overflow horizontally', async ({ page }) => {
  await mockApis(page);
  await page.goto('./');
  await expect(page.getByRole('complementary', { name: 'Outras formas de achar seu gêmeo musical' }).getByRole('link')).toHaveCount(5);
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
  await page.getByRole('button', { name: 'Testar com dados de exemplo' }).click();
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  expect(overflow).toBeLessThanOrEqual(0);
});

test('the plugin tab follows the light theme; the site on its own stays dark', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'light' });
  await mockApis(page);
  const background = () => page.evaluate(() => getComputedStyle(document.documentElement).backgroundColor);
  const token = () => page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--bg').trim());

  await page.goto('./?lang=pt');
  await expect(page.locator('html')).not.toHaveClass(/embed/);
  const dark = [await token(), await background()];

  await page.goto('./?lb=voce&lang=pt&embed=1');
  await expect(page.locator('html')).toHaveClass(/embed/);
  const light = [await token(), await background()];
  expect(light[0]).not.toBe(dark[0]);
  expect(light[1]).not.toBe(dark[1]);

  await page.emulateMedia({ colorScheme: 'dark' });
  await expect.poll(token).toBe(dark[0]);
});
