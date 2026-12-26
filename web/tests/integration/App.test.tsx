import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import App from '../../src/App';
import { fakeFetch } from '../fixtures/api';

beforeEach(() => {
  localStorage.setItem('twin.lang', 'pt');
  window.history.replaceState(null, '', '/');
});

describe('App', () => {
  it('Modo Demo shows a full result without any network call', async () => {
    const calls: string[] = [];
    vi.stubGlobal('fetch', fakeFetch(calls));
    render(<App />);

    await userEvent.click(screen.getByRole('button', { name: 'Testar com dados de exemplo' }));

    expect(screen.getByText(/Modo demo/)).toBeInTheDocument();
    expect(screen.getByTestId('compatibility')).toHaveTextContent(/^\d+%$/);
    expect(screen.getByTestId('core')).toHaveTextContent('Caetano Veloso');
    expect(screen.getByTestId('gift')).not.toHaveTextContent('—');
    expect(screen.getByRole('button', { name: 'Baixar card em PNG' })).toBeEnabled();
    expect(calls).toEqual([]);
  });

  it('finds the twin through ListenBrainz', async () => {
    vi.stubGlobal('fetch', fakeFetch());
    render(<App />);

    await userEvent.type(screen.getByLabelText('Usuário do ListenBrainz'), 'voce');
    await userEvent.click(screen.getByRole('button', { name: 'Encontrar meu gêmeo' }));

    const card = await screen.findByTestId('twin-card');
    expect(within(card).getByText('@gemea')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Seu outro eu' })).toHaveFocus();
    expect(screen.getByTestId('core')).toHaveTextContent('Caetano Veloso');
    expect(screen.getByTestId('outlier')).toHaveTextContent('Hermeto Pascoal');
    expect(screen.getByTestId('gift')).toHaveTextContent('Baby');
    expect(screen.getByRole('link', { name: 'Ver perfil no ListenBrainz' })).toHaveAttribute('href', 'https://listenbrainz.org/user/gemea/');
    expect(localStorage.getItem('twin.lb')).toBe('voce');

    await userEvent.click(screen.getByRole('button', { name: 'Ver primo' }));
    expect(await screen.findByText('@primo')).toBeInTheDocument();
  });

  it('shows a clear message for a new account without statistics', async () => {
    vi.stubGlobal('fetch', fakeFetch());
    render(<App />);

    await userEvent.type(screen.getByLabelText('Usuário do ListenBrainz'), 'novato');
    await userEvent.click(screen.getByRole('button', { name: 'Encontrar meu gêmeo' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('dados de exemplo');
  });

  it('asks for at least one user name', async () => {
    render(<App />);
    await userEvent.click(screen.getByRole('button', { name: 'Encontrar meu gêmeo' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Preencha seu usuário do ListenBrainz.');
  });

  it('keeps ListenBrainz in the center and Last.fm optional, explaining the Pro key', () => {
    localStorage.clear();
    localStorage.setItem('twin.lang', 'pt');
    const { container } = render(<App />);

    expect(screen.getByLabelText('Usuário do ListenBrainz')).toBeVisible();
    const lastfm = container.querySelector('details.settings') as HTMLDetailsElement;
    expect(lastfm.open).toBe(false);
    expect(within(lastfm).getByText('Também usar o Last.fm (opcional)')).toBeInTheDocument();
    expect(lastfm).toHaveTextContent('Last.fm Pro');
    expect(within(lastfm).getByRole('link', { name: 'importar no ListenBrainz' })).toHaveAttribute('href', 'https://listenbrainz.org/settings/import/');
  });

  it('opens an invite link in compare mode and compares with Last.fm', async () => {
    localStorage.setItem('twin.lastfmKey', 'test-key');
    window.history.replaceState(null, '', '/?with=lfm:amiga');
    vi.stubGlobal('fetch', fakeFetch());
    render(<App />);

    expect(screen.getByText('amiga te convidou para comparar o gosto musical.')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Comparar com alguém' })).toBeChecked();
    await userEvent.type(screen.getByLabelText('Usuário do Last.fm'), 'voce_lfm');
    await userEvent.click(screen.getByRole('button', { name: 'Comparar' }));

    expect(await screen.findByText('@amiga')).toBeInTheDocument();
    expect(screen.getByText('Comparação direta entre os dois perfis.')).toBeInTheDocument();

    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    await userEvent.click(screen.getByRole('button', { name: 'Copiar link de convite' }));
    expect(writeText).toHaveBeenCalledWith('http://localhost:3000/?with=lfm%3Avoce_lfm');
  });

  it('lists other sites to find a musical twin, as plain external links', async () => {
    localStorage.setItem('twin.lb', 'rob');
    render(<App />);
    const block = screen.getByRole('complementary', { name: 'Outras formas de achar seu gêmeo musical' });
    const links = within(block).getAllByRole('link');
    expect(links.map((a) => a.getAttribute('href'))).toEqual([
      'https://listenbrainz.org/user/rob/',
      'https://www.last.fm/',
      'https://listenlab.fm/compare/make',
      'https://musictaste.space/',
      'https://support.spotify.com/us/article/social-recommendations-in-playlists/',
    ]);
    for (const a of links) {
      expect(a).toHaveAttribute('target', '_blank');
      expect(a).toHaveAttribute('rel', 'noreferrer');
      expect(a).toHaveAccessibleName(/\(abre em nova aba\)$/);
    }
    expect(within(block).queryByRole('img')).toBeNull();
    expect(block).toHaveTextContent('Spotify · playlist compartilhada');

    await userEvent.type(screen.getByLabelText('Usuário do Last.fm'), 'a/b');
    expect(within(block).getByRole('link', { name: /Last\.fm Neighbours/ })).toHaveAttribute('href', 'https://www.last.fm/user/a%2Fb/neighbours');

    await userEvent.click(screen.getByRole('button', { name: 'Mudar o idioma para inglês' }));
    expect(screen.getByRole('complementary', { name: 'Other ways to find your musical twin' })).toBeInTheDocument();
    expect(within(block).getAllByRole('link')[0]).toHaveAccessibleName('ListenBrainz (opens in a new tab)');
  });

  it('offers feedback and bug links to the GitHub issue forms', async () => {
    vi.stubGlobal('fetch', fakeFetch());
    render(<App />);
    const footer = screen.getByRole('contentinfo');
    const feedback = within(footer).getByRole('link', { name: 'Enviar feedback (abre em nova aba)' });
    expect(feedback).toHaveAttribute('href', 'https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=feedback.yml');
    expect(feedback).toHaveAttribute('rel', 'noreferrer');
    expect(within(footer).getByRole('link', { name: 'Relatar um problema (abre em nova aba)' }))
      .toHaveAttribute('href', 'https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=bug_report.yml');

    await userEvent.click(screen.getByRole('button', { name: 'Testar com dados de exemplo' }));
    expect(screen.getByRole('link', { name: 'Conte o que melhorar (abre em nova aba)' }))
      .toHaveAttribute('href', 'https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=feedback.yml');
  });

  it('opened from the plugin page (?lb=&lang=&embed=1), searches right away in the compact layout', async () => {
    vi.stubGlobal('fetch', fakeFetch());
    window.history.replaceState(null, '', '/?lb=voce&lang=en&embed=1');
    render(<App />);

    // The form never shows on the way to the result, and the focus stays where the plugin page left it.
    expect(screen.queryByLabelText('ListenBrainz user name')).toBeNull();
    expect(screen.getByRole('status')).toHaveTextContent('Fetching listening history…');
    const card = await screen.findByTestId('twin-card');
    expect(within(card).getByText('@gemea')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Your other self' })).not.toHaveFocus();
    expect(document.documentElement).toHaveClass('embed');

    // A result the user asks for takes the focus, as on the site.
    await userEvent.click(screen.getByRole('button', { name: 'View primo' }));
    expect(await screen.findByText('@primo')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Your other self' })).toHaveFocus();
    document.documentElement.classList.remove('embed');
  });

  it('opened from the plugin page for a new account, says why first instead of showing the whole form', async () => {
    vi.stubGlobal('fetch', fakeFetch());
    window.history.replaceState(null, '', '/?lb=novato&lang=pt&embed=1');
    render(<App />);

    expect(await screen.findByRole('alert')).toHaveTextContent('ainda não tem músicas no ListenBrainz');
    expect(screen.getByText('ListenBrainz · @novato')).toBeInTheDocument();
    expect(screen.queryByLabelText('Usuário do ListenBrainz')).toBeNull();
    // Waiting is the only cure for a new account, so the example is the button in evidence.
    expect(screen.getByRole('button', { name: 'Testar com dados de exemplo' })).toHaveClass('primary');
    expect(screen.getByRole('button', { name: 'Tentar de novo' })).toHaveClass('secondary');

    await userEvent.click(screen.getByRole('button', { name: 'Buscar outro usuário' }));
    const field = screen.getByLabelText('Usuário do ListenBrainz');
    expect(field).toHaveValue('novato');
    expect(field).toHaveFocus();
    expect(screen.queryByRole('alert')).toBeNull();
    document.documentElement.classList.remove('embed');
  });

  it('opened from the plugin page without connection, tries again on request', async () => {
    const online = fakeFetch();
    let offline = true;
    vi.stubGlobal('fetch', (input: string | URL | Request) => (offline ? Promise.reject(new TypeError('Failed to fetch')) : online(input)));
    window.history.replaceState(null, '', '/?lb=voce&lang=pt&embed=1');
    render(<App />);

    expect(await screen.findByRole('alert')).toHaveTextContent('Sem conexão com o serviço.');
    expect(screen.getByRole('button', { name: 'Tentar de novo' })).toHaveClass('primary');
    offline = false;
    await userEvent.click(screen.getByRole('button', { name: 'Tentar de novo' }));
    expect(await screen.findByTestId('twin-card')).toHaveTextContent('@gemea');
    expect(screen.getByRole('heading', { name: 'Seu outro eu' })).toHaveFocus();
    document.documentElement.classList.remove('embed');
  });

  it('switches to English', async () => {
    render(<App />);
    await userEvent.click(screen.getByRole('button', { name: 'Mudar o idioma para inglês' }));
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Audio Twin');
    expect(document.documentElement.lang).toBe('en');
  });
});
