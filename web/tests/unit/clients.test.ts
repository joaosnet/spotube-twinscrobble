import { describe, expect, it } from 'vitest';
import { ApiError } from '../../src/lib/http';
import { LastfmApi } from '../../src/lib/lastfm';
import { ListenBrainzApi } from '../../src/lib/listenbrainz';
import { compareWith, findTwin } from '../../src/lib/twin';
import { fakeFetch } from '../fixtures/api';

const apis = (calls: string[] = []) => ({
  lb: new ListenBrainzApi(fakeFetch(calls)),
  lfm: new LastfmApi('test-key', fakeFetch(calls)),
});

describe('ListenBrainz twin search', () => {
  it('uses similar-users and compares artist stats', async () => {
    const calls: string[] = [];
    const result = await findTwin(apis(calls), { listenbrainz: 'voce' });
    expect(result.twin.name).toBe('gemea');
    expect(result.listenbrainzSimilarity).toBe(0.82);
    expect(result.core?.name).toBe('Caetano Veloso');
    expect(result.outlier?.name).toBe('Hermeto Pascoal');
    expect(result.gift?.title).toBe('Baby');
    expect(result.candidates.map((c) => c.user)).toEqual(['gemea', 'primo']);
    expect(calls.some((u) => u.includes('/similar-users'))).toBe(true);
    expect(calls.some((u) => u.includes('/stats/user/gemea/artists'))).toBe(true);
  });

  it('can switch to another candidate', async () => {
    const result = await findTwin(apis(), { listenbrainz: 'voce' }, { user: 'primo', source: 'listenbrainz', url: '', similarity: 0.4 });
    expect(result.twin.name).toBe('primo');
    expect(result.core?.name).toBe('Radiohead');
  });

  it('counts the latest plays when the statistics are not computed yet, for me and for the twin', async () => {
    const calls: string[] = [];
    const result = await findTwin(apis(calls), { listenbrainz: 'recente' });
    expect(result.twin.name).toBe('recente2');
    expect(result.listenbrainzSimilarity).toBe(0.15);
    expect(result.me.artists.map((a) => [a.name, a.plays])).toEqual([['Gal Costa', 2], ['Caetano Veloso', 1], ['Radiohead', 1]]);
    expect(result.twin.artists.map((a) => [a.name, a.plays])).toEqual([['Gal Costa', 3], ['Caetano Veloso', 1]]);
    expect(result.twin.tracks.map((t) => t.artist)).toContain('Gal Costa & Caetano Veloso');
    expect(result.core?.name).toBe('Gal Costa');
    expect(result.gift?.title).toBe('Vaca Profana');
    expect(calls.filter((u) => u.includes('/listens?count=1000'))).toHaveLength(2);
  });

  it('fills only the list that ListenBrainz has not computed', async () => {
    const lb = apis().lb;
    const profile = await lb.profile('semfaixas');
    expect(profile.artists.map((a) => [a.name, a.plays])).toEqual([['Gal Costa', 90]]);
    expect(profile.tracks.map((t) => [t.title, t.plays])).toEqual([['Baby', 2], ['Reckoner', 1]]);
  });

  it('keeps the artists when the plays cannot be read', async () => {
    const fake = fakeFetch();
    const lb = new ListenBrainzApi(async (url) =>
      String(url).includes('/listens') ? new Response('{}', { status: 500 }) : fake(url));
    const profile = await lb.profile('semfaixas');
    expect(profile.artists).toHaveLength(1);
    expect(profile.tracks).toEqual([]);
    await expect(lb.profile('recente')).rejects.toBeInstanceOf(ApiError);
  });

  it('keeps artists with the same name and different IDs apart in the latest plays', async () => {
    const play = (id?: string) => ({
      track_metadata: { track_name: 'Song', artist_name: 'Nirvana', mbid_mapping: id ? { artists: [{ artist_credit_name: 'Nirvana', artist_mbid: id }] } : null },
    });
    const listens = [play('us'), play('us'), play('uk'), play()];
    const lb = new ListenBrainzApi(async () => new Response(JSON.stringify({ payload: { listens } })));
    const { artists } = await lb.recentTop('x');
    expect(artists.map((a) => [a.mbid, a.plays])).toEqual([['us', 3], ['uk', 1]]);
  });

  it('does not fetch the plays when the statistics are ready', async () => {
    const calls: string[] = [];
    await findTwin(apis(calls), { listenbrainz: 'voce' });
    expect(calls.some((u) => u.includes('/listens'))).toBe(false);
  });

  it('explains when the profile has no plays yet', async () => {
    await expect(findTwin(apis(), { listenbrainz: 'novato' })).rejects.toMatchObject({ message: 'no-history' });
  });

  it('reports unknown users', async () => {
    await expect(findTwin(apis(), { listenbrainz: 'ninguem' })).rejects.toMatchObject({ code: 'not-found' });
  });
});

describe('Last.fm', () => {
  it('finds the most compatible friend when only Last.fm is given', async () => {
    const result = await findTwin(apis(), { lastfm: 'voce_lfm' });
    expect(result.method).toBe('lastfm-friends');
    expect(result.twin.name).toBe('amiga');
    expect(result.candidates[0].user).toBe('amiga');
  });

  it('merges both services without double counting', async () => {
    const result = await compareWith(apis(), { listenbrainz: 'voce', lastfm: 'voce_lfm' }, { source: 'lastfm', user: 'amiga' });
    const caetano = result.me.artists.find((a) => a.key === 'caetano veloso');
    expect(caetano?.plays).toBe(320);
    expect(result.me.accounts.map((a) => a.source)).toEqual(['listenbrainz', 'lastfm']);
    expect(result.gift?.title).toBe('Hyperballad');
  });

  it('ignores Last.fm without a key when ListenBrainz is also given', async () => {
    const calls: string[] = [];
    const noKey = { lb: new ListenBrainzApi(fakeFetch(calls)), lfm: new LastfmApi('', fakeFetch(calls)) };
    const result = await findTwin(noKey, { listenbrainz: 'voce', lastfm: 'voce_lfm' });
    expect(result.method).toBe('listenbrainz-similar-users');
    expect(calls.some((u) => u.includes('audioscrobbler'))).toBe(false);
  });

  it('asks for an API key when none is set', async () => {
    const lfm = new LastfmApi('', fakeFetch());
    await expect(lfm.topArtists('voce_lfm')).rejects.toMatchObject({ message: 'lastfm-key-missing' });
  });

  it('reports a refused key', async () => {
    const lfm = new LastfmApi('wrong', fakeFetch());
    await expect(lfm.topArtists('voce_lfm')).rejects.toBeInstanceOf(ApiError);
  });
});

describe('rate limits', () => {
  it('reports 429 with the reset time', async () => {
    const fetcher = async () => new Response('{}', { status: 429, headers: { 'X-RateLimit-Reset-In': '30' } });
    await expect(new ListenBrainzApi(fetcher).similarUsers('x')).rejects.toMatchObject({ code: 'rate-limited', retryInSeconds: 30 });
  });

  it('retries once after a short wait', async () => {
    let n = 0;
    const fetcher = async () =>
      ++n === 1
        ? new Response('{}', { status: 429, headers: { 'X-RateLimit-Reset-In': '0.01' } })
        : new Response(JSON.stringify({ payload: [] }), { status: 200 });
    await expect(new ListenBrainzApi(fetcher).similarUsers('x')).resolves.toEqual([]);
    expect(n).toBe(2);
  });
});
