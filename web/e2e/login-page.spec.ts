import { expect, test, type Page } from '@playwright/test';

/**
 * The plugin's sign-in page (the file Spotube shows in its WebView), opened straight from the
 * repository. The test plays the plugin's part: it reads what the page sent with `twinTake()`
 * and answers with `twinUpdate()`. Nothing reaches the internet.
 */
const PAGE = new URL('../../plugin/spotube_plugin_twinscrobble/src/loginPage/login.html', import.meta.url).href;
const SITE = 'https://joaosnet.github.io/spotube-twinscrobble/';

interface Sent { action: string; [field: string]: unknown }
interface PluginPage { twinTake(): string; twinUpdate(state: object): string }

const sent = (page: Page) =>
  page.evaluate(() => (JSON.parse((window as unknown as PluginPage).twinTake()) as (Sent & { id?: number })[]).map((m) => { delete m.id; return m as Sent; }));
const answer = (page: Page, state: object) => page.evaluate((s) => (window as unknown as PluginPage).twinUpdate(s), state);

test.use({ locale: 'pt-BR' });

test.beforeEach(async ({ page }) => {
  await page.route(/^https?:/, (route) => route.fulfill({ contentType: 'text/html', body: '<!doctype html><title>stub</title>' }));
  await page.clock.install();
  await page.goto(PAGE);
  expect(await sent(page)).toEqual([{ action: 'status' }]);
});

test('connecting: only the token is sent, and the page says what happens next', async ({ page }) => {
  await answer(page, {});
  await expect(page.locator('html')).toHaveAttribute('lang', 'pt-BR');
  await expect(page.locator('#global')).toHaveText('Conecte o ListenBrainz para começar.');

  // Last.fm left filled in and folded away again stays out of the message.
  await page.locator('#lfm-summary').click();
  await page.getByLabel('Usuário do Last.fm').fill('alguem');
  await page.getByLabel('Senha do Last.fm').fill('senha-de-teste');
  await page.locator('#lfm-summary').click();
  await page.getByLabel('Token de usuário do ListenBrainz').fill('  token-de-teste  ');
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();

  expect(await sent(page)).toEqual([{ action: 'save', lbToken: 'token-de-teste' }]);
  await expect(page.getByRole('button', { name: 'Conectando…' })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Fechar' })).toBeEnabled();

  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainz: { ok: true, message: 'ouvinte' } });
  await expect(page.getByRole('heading', { name: 'Pronto!' })).toBeFocused();
  await expect(page.locator('#lb-who')).toHaveText('✓ Conectado como ouvinte');
  await expect(page.locator('#said')).toHaveText('Conectado como ouvinte.');
  await expect(page.getByLabel('Token de usuário do ListenBrainz')).toBeHidden();
  await expect(page.getByLabel('Token de usuário do ListenBrainz')).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Conectar', exact: true })).toBeHidden();
});

test('Connect with nothing typed points at the token field', async ({ page }) => {
  await answer(page, {});
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();

  const token = page.getByLabel('Token de usuário do ListenBrainz');
  await expect(token).toBeFocused();
  await expect(token).toHaveAttribute('aria-invalid', 'true');
  await expect(page.locator('#lb-state')).toHaveText('Cole primeiro o token do ListenBrainz (ou preencha o Last.fm).');
  expect(await sent(page)).toEqual([]);
  await token.fill('x');
  await expect(token).not.toHaveAttribute('aria-invalid', 'true');
});

test('without an answer from Spotube, the page unlocks for another try', async ({ page }) => {
  await answer(page, {});
  await page.getByLabel('Token de usuário do ListenBrainz').fill('token-de-teste');
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();

  await page.clock.fastForward(13_000);
  await expect(page.locator('#global')).toContainText('O Spotube ainda não respondeu.');
  await expect(page.getByRole('button', { name: 'Conectando…' })).toBeDisabled();
  await page.clock.fastForward(33_000);
  await expect(page.locator('#global')).toContainText('O Spotube não respondeu. Tente de novo');
  await expect(page.getByRole('button', { name: 'Conectar', exact: true })).toBeEnabled();
});

test('a saved token that stopped working asks for the token again', async ({ page }) => {
  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainzAuthError: 'ListenBrainz refused the token (HTTP 401)' });

  await expect(page.locator('#lb-who')).toHaveText('! Conta: ouvinte');
  await expect(page.getByText('O ListenBrainz deixou de aceitar o token salvo.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Pronto!' })).toBeHidden();
  await expect(page.getByText('Crie uma conta grátis em')).toBeHidden();
  await page.getByLabel('Token de usuário do ListenBrainz').fill('token-novo');
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();
  expect(await sent(page)).toEqual([{ action: 'save', lbToken: 'token-novo' }]);
});

test('a Last.fm session that stopped working asks for the password and keeps the saved key', async ({ page }) => {
  await answer(page, { listenbrainzUser: 'ouvinte', lastfmUser: 'ouvinte_lfm', lastfmCustomKey: true, lastfmAuthError: 'Last.fm error 9' });

  await expect(page.locator('#lfm-who')).toHaveText('! Conta: ouvinte_lfm');
  await expect(page.getByText('O Last.fm deixou de aceitar a sessão salva.')).toBeVisible();
  await expect(page.getByLabel('Usuário do Last.fm')).toHaveValue('ouvinte_lfm');
  await expect(page.getByText('Sua API key do Last.fm já está salva e será usada.')).toBeVisible();
  await expect(page.getByLabel('API key')).toBeHidden();
  await page.getByLabel('Senha do Last.fm').fill('senha-de-teste');
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();
  expect(await sent(page)).toEqual([{ action: 'save', lfmUser: 'ouvinte_lfm', lfmPassword: 'senha-de-teste' }]);
});

test('Disconnect asks first, and Change token can be cancelled', async ({ page }) => {
  await answer(page, { listenbrainzUser: 'ouvinte' });
  const account = page.locator('#lb-connected');

  await account.getByRole('button', { name: 'Trocar token' }).click();
  await expect(page.getByLabel('Token de usuário do ListenBrainz')).toBeFocused();
  await account.getByRole('button', { name: 'Cancelar' }).click();
  await expect(page.getByLabel('Token de usuário do ListenBrainz')).toBeHidden();

  await account.getByRole('button', { name: 'Desconectar' }).click();
  await expect(account).toContainText('As músicas ainda não enviadas serão descartadas.');
  await expect(account.getByRole('button', { name: 'Cancelar' })).toBeFocused();
  expect(await sent(page)).toEqual([]);
  await account.getByRole('button', { name: 'Cancelar' }).click();
  await expect(account.getByRole('button', { name: 'Desconectar' })).toBeFocused();

  await account.getByRole('button', { name: 'Desconectar' }).click();
  await account.getByRole('button', { name: 'Desconectar' }).click();
  expect(await sent(page)).toEqual([{ action: 'logout', which: 'listenbrainz' }]);
  await answer(page, {});
  await expect(page.locator('#said')).toHaveText('Desconectado.');
  await expect(page.getByLabel('Token de usuário do ListenBrainz')).toBeVisible();
});

test('the tabs follow the keyboard, and "My twin" fills the screen with the site', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 640 });
  await answer(page, { listenbrainzUser: 'ouvinte teste' });
  const accounts = page.getByRole('tab', { name: 'Contas' });
  const twin = page.getByRole('tab', { name: 'Meu gêmeo' });
  await expect(page.getByRole('tablist')).toHaveAccessibleName('Seções');

  await accounts.focus();
  await page.keyboard.press('ArrowRight');
  await expect(twin).toBeFocused();
  await expect(twin).toHaveAttribute('aria-selected', 'true');
  await expect(accounts).toHaveAttribute('tabindex', '-1');

  const frame = page.locator('#twin-frame');
  await expect(frame).toHaveAttribute('src', `${SITE}#lb=ouvinte%20teste&lang=pt&embed=1`);
  await expect(frame).toHaveAttribute('title', 'Seu gêmeo musical');
  await expect(page.getByRole('link', { name: 'Abrir no navegador' })).toHaveAttribute('href', `${SITE}#lb=ouvinte%20teste&lang=pt`);
  // Only the site scrolls: the page itself fits the screen.
  expect(await page.evaluate(() => document.documentElement.scrollHeight - window.innerHeight)).toBeLessThanOrEqual(0);
  expect((await frame.boundingBox())!.height).toBeGreaterThanOrEqual(400);

  await page.keyboard.press('Home');
  await expect(accounts).toBeFocused();
  await expect(page.locator('#panel-twin')).toBeHidden();
});

test('without internet, "My twin" says so and loads the site when the connection is back', async ({ page, context }) => {
  await answer(page, { listenbrainzUser: 'ouvinte' });
  await context.setOffline(true);
  await page.getByRole('tab', { name: 'Meu gêmeo' }).click();

  await expect(page.getByText('Sem internet. Conecte-se e tente de novo.')).toBeVisible();
  await expect(page.locator('#twin-frame')).toBeHidden();
  await expect(page.locator('#twin-frame')).not.toHaveAttribute('src', /./);

  await context.setOffline(false);
  await expect(page.locator('#twin-frame')).toHaveAttribute('src', `${SITE}#lb=ouvinte&lang=pt&embed=1`);
  await expect(page.locator('#twin-frame')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Recarregar' })).toBeVisible();
});

test.describe('other languages', () => {
  test.use({ locale: 'es-ES' });
  test('Spanish page, and the twin tab without an account sends back to Accounts', async ({ page }) => {
    await answer(page, {});
    await expect(page.locator('html')).toHaveAttribute('lang', 'es');
    await expect(page.getByRole('button', { name: 'Conectar', exact: true })).toBeVisible();

    await page.getByRole('tab', { name: 'Mi gemelo' }).click();
    await expect(page.getByText('Conecta ListenBrainz en la pestaña Cuentas')).toBeVisible();
    await expect(page.locator('#twin-frame')).toBeHidden();
    await page.getByRole('button', { name: 'Ir a Cuentas' }).click();
    await expect(page.getByRole('tab', { name: 'Cuentas' })).toBeFocused();

    await answer(page, { listenbrainzUser: 'oyente' });
    await page.getByRole('tab', { name: 'Mi gemelo' }).click();
    await expect(page.locator('#twin-frame')).toHaveAttribute('src', `${SITE}#lb=oyente&lang=es&embed=1`);
  });
});
