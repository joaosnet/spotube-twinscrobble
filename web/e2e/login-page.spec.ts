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
/** Same, with the ids: the plugin repeats them in its answers (`replyTo`). */
const sentWithIds = (page: Page) =>
  page.evaluate(() => JSON.parse((window as unknown as PluginPage).twinTake()) as (Sent & { id: number })[]);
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

test('waiting plays: the reason, "Try now" and its result', async ({ page }) => {
  const at = await page.evaluate(() => Date.now());
  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainzSync: { queued: 3, error: { kind: 'retry', detail: 'HTTP 503', at } } });
  const box = page.locator('#lb-sync');
  await expect(box).toContainText('3 músicas esperando o envio.');
  await expect(page.locator('#lb-sync-error')).toContainText('não deu para falar com o ListenBrainz');
  await expect(page.locator('#lb-sync-error small')).toHaveText('HTTP 503');
  await expect(page.locator('#lfm-sync')).toBeHidden();

  await box.getByRole('button', { name: 'Tentar agora' }).click();
  await box.getByRole('button', { name: 'Enviando…' }).click({ force: true }); // a second click sends nothing
  const requests = await sentWithIds(page);
  expect(requests).toEqual([{ action: 'retry', which: 'listenbrainz', id: expect.any(Number) }]);
  const { id } = requests[0];

  // Another sending that ends first, or an older answer that comes late, is not this one's result.
  const waiting = { background: true, listenbrainzUser: 'ouvinte', listenbrainzSync: { queued: 3 } };
  for (const other of [{}, { replyTo: id - 1 }]) {
    await answer(page, { ...waiting, ...other });
    await expect(box.getByRole('button', { name: 'Enviando…' })).toHaveAttribute('aria-disabled', 'true');
    await expect(page.locator('#said')).toHaveText('');
  }

  await answer(page, { background: true, replyTo: id, listenbrainzUser: 'ouvinte', listenbrainzSync: {} });
  await expect(page.locator('#lb-sync-text')).toHaveText('Nenhuma música esperando o envio.');
  await expect(page.locator('#lb-sync-error')).toBeHidden();
  await expect(page.locator('#said')).toHaveText('Nenhuma música esperando o envio.');
  await expect(page.locator('#lb-retry')).toBeHidden();
  await expect(box.getByRole('button', { name: 'Pausar' })).toBeFocused();
});

test('"Try now" without an answer comes back, and waits when the service asked to', async ({ page }) => {
  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainzSync: { queued: 1 } });
  await expect(page.locator('#lb-sync-text')).toHaveText('1 música esperando o envio.');
  await page.getByRole('button', { name: 'Tentar agora' }).click();
  await page.clock.fastForward(46_000);
  await expect(page.getByRole('button', { name: 'Tentar agora' })).toHaveAttribute('aria-disabled', 'false');
  await expect(page.locator('#global')).toContainText('O Spotube não respondeu.');

  const blockedUntil = await page.evaluate(() => Date.now() + 60_000);
  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainzSync: { queued: 1, blockedUntil } });
  await expect(page.locator('#lb-sync-text')).toContainText('O ListenBrainz pediu para esperar até');
  await expect(page.locator('#lb-retry')).toBeHidden();
  await page.clock.fastForward(61_000);
  await expect(page.locator('#lb-retry')).toBeVisible();
  await expect(page.locator('#lb-sync-text')).toHaveText('1 música esperando o envio.');
});

test('a service can be paused and resumed without disconnecting', async ({ page }) => {
  const both = { listenbrainzUser: 'ouvinte', lastfmUser: 'ouvinte_lfm' };
  await answer(page, { ...both, listenbrainzSync: {}, lastfmSync: {} });
  const box = page.locator('#lfm-sync');
  await box.getByRole('button', { name: 'Pausar' }).click();
  expect(await sent(page)).toEqual([{ action: 'pause', which: 'lastfm' }]);
  await answer(page, { ...both, listenbrainzSync: {}, lastfmSync: { paused: true, queued: 2 } });
  await expect(page.locator('#lfm-sync-text')).toHaveText('Pausado: o que você ouvir agora não é registrado no Last.fm. 2 músicas esperando o envio.');
  await expect(page.locator('#said')).toContainText('Pausado:');
  await expect(page.locator('#lfm-retry')).toBeHidden();
  await expect(page.locator('#lb-sync').getByRole('button', { name: 'Pausar' })).toBeVisible();

  await box.getByRole('button', { name: 'Retomar' }).click();
  expect(await sent(page)).toEqual([{ action: 'resume', which: 'lastfm' }]);
});

test('sending in the background does not unlock a sign-in still in progress', async ({ page }) => {
  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainzSync: { queued: 1 } });
  await page.getByRole('button', { name: 'Trocar token' }).click();
  await page.getByLabel('Token de usuário do ListenBrainz').fill('token-novo');
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();
  await answer(page, { background: true, listenbrainzUser: 'ouvinte', listenbrainzSync: {} });
  await expect(page.getByRole('button', { name: 'Conectando…' })).toBeDisabled();
  await expect(page.getByLabel('Token de usuário do ListenBrainz')).toHaveValue('token-novo');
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

test('disconnecting forgets the secrets typed and not sent', async ({ page }) => {
  const both = { listenbrainzUser: 'ouvinte', lastfmUser: 'ouvinte_lfm' };
  await answer(page, { ...both, lastfmAuthError: 'Last.fm error 9' });
  await page.getByRole('button', { name: 'Trocar token' }).click();
  await page.locator('#lb-token').fill('token-novo');
  await page.locator('#lfm-password').fill('senha-de-teste');
  await page.evaluate(() => { (document.getElementById('lfm-secret') as HTMLInputElement).value = 'segredo-de-teste'; });

  await page.locator('#lb-logout').click();
  await page.locator('#lb-logout-yes').click();
  await page.locator('#lfm-logout').click();
  await page.locator('#lfm-logout-yes').click();
  await answer(page, {});

  for (const field of ['#lb-token', '#lfm-password', '#lfm-secret']) await expect(page.locator(field)).toHaveValue('');
});

test('a sign-in that could not be saved says so and can be tried again', async ({ page }) => {
  await answer(page, {});
  await page.getByLabel('Token de usuário do ListenBrainz').fill('token-de-teste');
  await page.getByRole('button', { name: 'Conectar', exact: true }).click();
  await answer(page, { listenbrainz: { ok: false, code: 'not-saved', message: 'Spotube could not store the sign-in' } });

  await expect(page.locator('#lb-state')).toContainText('O Spotube não conseguiu salvar esta conta.');
  await expect(page.getByRole('button', { name: 'Conectar', exact: true })).toBeEnabled();
});

for (const colorScheme of ['dark', 'light'] as const) {
  test.describe(`${colorScheme} theme`, () => {
    test.use({ colorScheme });

    test('the colors of DESIGN.md keep the contrast', async ({ page }) => {
      const weak = await page.evaluate(() => {
        const style = getComputedStyle(document.documentElement);
        const light = (token: string) => {
          const hex = style.getPropertyValue(token).trim();
          const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
          return 0.2126 * r! + 0.7152 * g! + 0.0722 * b!;
        };
        const ratio = (a: string, b: string) => {
          const [hi, lo] = [light(a), light(b)].sort((x, y) => y - x);
          return (hi! + 0.05) / (lo! + 0.05);
        };
        const pairs: [string, string, number][] = [
          ...['--text', '--muted', '--ok', '--warn', '--err'].map((t): [string, string, number] => [t, '--card', 4.5]),
          ['--text', '--bg', 4.5], ['--muted', '--bg', 4.5], ['--text', '--raised', 4.5], ['--err', '--raised', 4.5],
          ['--accent', '--raised', 4.5], ['--on-action', '--action', 4.5],
          ['--edge', '--bg', 3], ['--edge', '--card', 3], ['--edge', '--field', 3], ['--focus', '--bg', 3], ['--focus', '--card', 3],
        ];
        return pairs.map(([a, b, min]) => ({ pair: `${a} on ${b}`, ratio: ratio(a, b), min })).filter((p) => !(p.ratio >= p.min));
      });
      expect(weak).toEqual([]);
    });

    test('nothing overflows sideways on a small phone', async ({ page }) => {
      await page.setViewportSize({ width: 320, height: 640 });
      await answer(page, { listenbrainzUser: 'um_nome_de_usuario_bem_comprido_mesmo_123', listenbrainzSync: { queued: 3 }, lastfmAuthError: 'x', lastfmUser: 'ouvinte' });
      expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
    });
  });
}

test('on a wide window, "My twin" uses the space and has no frame around it', async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 960 });
  await answer(page, { listenbrainzUser: 'ouvinte' });
  await page.getByRole('tab', { name: 'Meu gêmeo' }).click();

  const frame = page.locator('#twin-frame');
  await expect.poll(async () => (await frame.boundingBox())?.width ?? 0).toBeGreaterThan(900);
  await expect(frame).toHaveCSS('border-top-width', '0px');
});

test('only one filled button shows at a time', async ({ page }) => {
  const filled = page.locator('button.primary:visible');
  await answer(page, { listenbrainzUser: 'ouvinte', listenbrainz: { ok: true, message: 'ouvinte' } });
  await expect(filled).toHaveText(['Ver meu gêmeo musical']);

  await page.locator('#lfm-summary').click();
  await expect(filled).toHaveText(['Conectar']);
  await expect(page.locator('#go-twin')).toBeVisible();
  await page.locator('#lfm-summary').click();
  await expect(filled).toHaveText(['Ver meu gêmeo musical']);

  await page.locator('#lb-connected').getByRole('button', { name: 'Trocar token' }).click();
  await expect(filled).toHaveText(['Conectar']);
});

for (const [who, style] of [['keyboard', 'solid'], ['mouse', 'none']] as const) {
  test(`after connecting with the ${who}, the focus ring on the title is ${style}`, async ({ page }) => {
    await answer(page, {});
    const token = page.getByLabel('Token de usuário do ListenBrainz');
    await token.fill('token-de-teste');
    if (who === 'keyboard') await token.press('Enter');
    else await page.getByRole('button', { name: 'Conectar', exact: true }).click();
    await answer(page, { listenbrainzUser: 'ouvinte', listenbrainz: { ok: true, message: 'ouvinte' } });

    const title = page.getByRole('heading', { name: 'Pronto!' });
    await expect(title).toBeFocused();
    await expect(title).toHaveCSS('outline-style', style);
  });
}
