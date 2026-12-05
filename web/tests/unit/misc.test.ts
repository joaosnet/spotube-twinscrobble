import { describe, expect, it } from 'vitest';
import { dictionaries } from '../../src/i18n';
import { cardModel, fitText } from '../../src/lib/card';
import { demoResult } from '../../src/lib/demo';
import { inviteLink, readInvite, readLaunch } from '../../src/lib/invite';

describe('invite links', () => {
  it('round-trips the inviter', () => {
    const link = inviteLink('https://joaosnet.github.io/spotube-twinscrobble/?x=1#top', { source: 'lastfm', user: 'joão' });
    expect(link).toBe('https://joaosnet.github.io/spotube-twinscrobble/?with=lfm%3Ajo%C3%A3o');
    expect(readInvite(new URL(link).search)).toEqual({ source: 'lastfm', user: 'joão' });
    expect(readInvite('?with=lb:rob')).toEqual({ source: 'listenbrainz', user: 'rob' });
  });

  it('ignores malformed values', () => {
    expect(readInvite('')).toBeUndefined();
    expect(readInvite('?with=xx:rob')).toBeUndefined();
    expect(readInvite('?with=lb:')).toBeUndefined();
    expect(readInvite(`?with=lb:${'a'.repeat(65)}`)).toBeUndefined();
  });
});

describe('launch options from the plugin page', () => {
  it('reads the ListenBrainz user, language and compact layout', () => {
    expect(readLaunch('?lb=rob&lang=en&embed=1')).toEqual({ lb: 'rob', lang: 'en', embed: true });
    expect(readLaunch('')).toEqual({ lb: undefined, lang: undefined, embed: false });
  });

  it('reads the same options after "#", so the name is not sent to the server', () => {
    expect(readLaunch('', '#lb=ouvinte%20teste&lang=pt&embed=1')).toEqual({ lb: 'ouvinte teste', lang: 'pt', embed: true });
    expect(readLaunch('?lb=velho', '#lb=novo').lb).toBe('novo');
  });

  it('ignores unknown languages and overlong names', () => {
    expect(readLaunch('?lang=xx').lang).toBeUndefined();
    expect(readLaunch(`?lb=${'a'.repeat(65)}`).lb).toBeUndefined();
  });
});

describe('card', () => {
  it('builds the card text from a result', () => {
    const model = cardModel(demoResult(), dictionaries.pt);
    expect(model.headline).toBe('MEU OUTRO EU MUSICAL');
    expect(model.percent).toMatch(/^\d{1,3}%$/);
    expect(model.rows).toHaveLength(3);
    expect(model.rows[0].value).toBe('Caetano Veloso');
  });

  it('shortens text that does not fit', () => {
    const measure = (s: string) => s.length * 10;
    expect(fitText('short', 100, measure)).toBe('short');
    const fitted = fitText('a very long artist name indeed', 100, measure);
    expect(fitted.endsWith('…')).toBe(true);
    expect(measure(fitted)).toBeLessThanOrEqual(100);
  });
});

describe('demo mode', () => {
  it('produces a complete result', () => {
    const r = demoResult();
    expect(r.method).toBe('demo');
    expect(r.core?.name).toBeTruthy();
    expect(r.outlier?.name).toBeTruthy();
    expect(r.gift?.title).toBeTruthy();
    expect(r.me.tracks.some((t) => t.key === r.gift!.key)).toBe(false);
    expect(r.compatibility).toBeGreaterThan(0);
  });
});
