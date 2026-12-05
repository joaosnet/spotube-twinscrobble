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

  it('explains when statistics are not ready yet', async () => {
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
