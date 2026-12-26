/**
 * Fake ListenBrainz and Last.fm APIs shared by the Vitest integration tests and the Playwright
 * E2E tests. All users here are invented test fixtures.
 */
export interface FakeResponse {
  status: number;
  body?: unknown;
  headers?: Record<string, string>;
}

const lbArtists: Record<string, [string, number][]> = {
  voce: [['Caetano Veloso', 300], ['Gal Costa', 200], ['Radiohead', 150], ['Hermeto Pascoal', 12]],
  gemea: [['Gal Costa', 260], ['Caetano Veloso', 240], ['Tim Maia', 90], ['Hermeto Pascoal', 8]],
  primo: [['Radiohead', 50], ['Björk', 40]],
  novato: [],
  recente: [],
  recente2: [],
  semfaixas: [['Gal Costa', 90]],
};
const lbRecordings: Record<string, [string, string, number][]> = {
  voce: [['Sozinho', 'Caetano Veloso', 30]],
  gemea: [['Sozinho', 'Caetano Veloso', 40], ['Baby', 'Gal Costa', 35], ['Ela Partiu', 'Tim Maia', 10]],
  primo: [['Reckoner', 'Radiohead', 9]],
  novato: [],
};
/** Plays of people whose all-time statistics ListenBrainz has not computed yet. */
const lbListens: Record<string, [string, string, string[]?][]> = {
  recente: [['Baby', 'Gal Costa'], ['Baby', 'Gal Costa'], ['sozinho (ao vivo)', 'caetano', ['Caetano Veloso']], ['Reckoner', 'Radiohead']],
  semfaixas: [['Baby', 'Gal Costa'], ['Baby', 'Gal Costa'], ['Reckoner', 'Radiohead']],
  recente2: [['Vaca Profana', 'Gal Costa'], ['Baby', 'Gal Costa'], ['Dueto', 'Gal e Caetano', ['Gal Costa', 'Caetano Veloso']]],
};
const lfmArtists: Record<string, [string, number][]> = {
  voce_lfm: [['caetano veloso', 320], ['Björk', 100], ['Gal Costa', 50]],
  amiga: [['Björk', 300], ['Caetano Veloso', 100]],
  amigo: [['Metallica', 500]],
};

export function fakeApi(rawUrl: string): FakeResponse {
  const url = new URL(rawUrl);
  if (url.hostname === 'api.listenbrainz.org') {
    const path = url.pathname;
    let m = path.match(/^\/1\/user\/([^/]+)\/similar-users$/);
    if (m) {
      const user = decodeURIComponent(m[1]);
      if (!(user in lbArtists)) return { status: 404, body: { code: 404, error: 'Cannot find user' } };
      if (user === 'novato') return { status: 200, body: { payload: [] } };
      if (user === 'recente') return { status: 200, body: { payload: [{ user_name: 'recente2', similarity: 0.15 }] } };
      return { status: 200, body: { payload: [{ user_name: 'gemea', similarity: 0.82 }, { user_name: 'primo', similarity: 0.4 }] } };
    }
    m = path.match(/^\/1\/user\/([^/]+)\/similar-to\/([^/]+)$/);
    if (m) return { status: 200, body: { payload: { user_name: decodeURIComponent(m[2]), similarity: 0.82 } } };
    m = path.match(/^\/1\/stats\/user\/([^/]+)\/artists$/);
    if (m) {
      const user = decodeURIComponent(m[1]);
      if (!(user in lbArtists)) return { status: 404, body: {} };
      if (lbArtists[user].length === 0) return { status: 204 };
      return { status: 200, body: { payload: { artists: lbArtists[user].map(([artist_name, listen_count]) => ({ artist_name, listen_count })) } } };
    }
    m = path.match(/^\/1\/stats\/user\/([^/]+)\/recordings$/);
    if (m) {
      const user = decodeURIComponent(m[1]);
      if (!lbRecordings[user]?.length) return { status: 204 };
      return {
        status: 200,
        body: { payload: { recordings: lbRecordings[user].map(([track_name, artist_name, listen_count]) => ({ track_name, artist_name, listen_count })) } },
      };
    }
    m = path.match(/^\/1\/user\/([^/]+)\/listens$/);
    if (m) {
      const listens = (lbListens[decodeURIComponent(m[1])] ?? []).map(([track_name, artist_name, credits]) => ({
        track_metadata: {
          track_name,
          artist_name,
          mbid_mapping: credits && {
            recording_name: track_name,
            artists: credits.map((name, i) => ({ artist_credit_name: name, join_phrase: i < credits.length - 1 ? ' & ' : '' })),
          },
        },
      }));
      return { status: 200, body: { payload: { count: listens.length, listens } } };
    }
    if (path.startsWith('/1/cf/recommendation/')) return { status: 204 };
    return { status: 404, body: {} };
  }
  if (url.hostname === 'ws.audioscrobbler.com') {
    const method = url.searchParams.get('method');
    const user = url.searchParams.get('user') ?? '';
    if (url.searchParams.get('api_key') !== 'test-key') return { status: 403, body: { error: 10, message: 'Invalid API key' } };
    if (!(user in lfmArtists)) return { status: 404, body: { error: 6, message: 'User not found' } };
    switch (method) {
      case 'user.getTopArtists':
        return { status: 200, body: { topartists: { artist: lfmArtists[user].map(([name, n]) => ({ name, playcount: String(n) })) } } };
      case 'user.getTopTracks':
        return { status: 200, body: { toptracks: { track: user === 'amiga' ? [{ name: 'Hyperballad', playcount: '20', artist: { name: 'Björk' } }] : [] } } };
      case 'user.getRecentTracks':
        return { status: 200, body: { recenttracks: { track: [{ name: 'Joga', artist: { '#text': 'Björk' } }] } } };
      case 'user.getFriends':
        return { status: 200, body: { friends: { user: [{ name: 'amigo' }, { name: 'amiga' }] } } };
      default:
        return { status: 400, body: { error: 3, message: 'Invalid method' } };
    }
  }
  return { status: 404, body: {} };
}

/** A `fetch` replacement backed by [fakeApi]. Records every requested URL in [calls]. */
export function fakeFetch(calls: string[] = []) {
  return async (input: string | URL | Request): Promise<Response> => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    calls.push(url);
    const r = fakeApi(url);
    return new Response(r.status === 204 ? null : JSON.stringify(r.body ?? {}), {
      status: r.status,
      headers: { 'Content-Type': 'application/json', ...(r.headers ?? {}) },
    });
  };
}
