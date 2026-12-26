import { ApiError, getJson, type FetchLike } from './http';
import { artist, track } from './match';
import type { ArtistStat, Profile, TrackStat } from './types';

export const LASTFM_API = 'https://ws.audioscrobbler.com/2.0/';
export const lastfmProfileUrl = (user: string) => `https://www.last.fm/user/${encodeURIComponent(user)}`;

type One<T> = T | T[] | undefined;
const list = <T>(value: One<T>): T[] => (value === undefined ? [] : Array.isArray(value) ? value : [value]);

interface LfmError { error?: number; message?: string }
interface TopArtists extends LfmError { topartists?: { artist: One<{ name: string; playcount: string; mbid?: string }> } }
interface TopTracks extends LfmError {
  toptracks?: { track: One<{ name: string; playcount: string; mbid?: string; artist: { name: string } }> };
}
interface RecentTracks extends LfmError {
  recenttracks?: { track: One<{ name: string; mbid?: string; artist: { '#text'?: string; name?: string } }> };
}
interface Friends extends LfmError { friends?: { user: One<{ name: string; url?: string }> } }

/**
 * Read-only Last.fm API calls. They only need a public API key (no password, no session).
 * The key comes from the build (VITE_LASTFM_API_KEY) or from the user's settings.
 */
export class LastfmApi {
  constructor(
    private readonly apiKey: string,
    private readonly fetcher: FetchLike = (u, i) => fetch(u, i),
  ) {}

  /** False when no key came from the build or from the visitor (Last.fm keys now need Last.fm Pro). */
  get hasKey(): boolean {
    return this.apiKey.trim().length > 0;
  }

  private async call<T extends LfmError>(method: string, params: Record<string, string>): Promise<T> {
    if (!this.apiKey) throw new ApiError('lastfm-key-missing', 'auth');
    const query = new URLSearchParams({ method, api_key: this.apiKey, format: 'json', ...params });
    const data = await getJson<T>(this.fetcher, `${LASTFM_API}?${query}`);
    if (!data) throw new ApiError('no-data', 'no-data');
    if (data.error) {
      if (data.error === 6) throw new ApiError('not-found', 'not-found');
      if (data.error === 29) throw new ApiError('rate-limited', 'rate-limited');
      if (data.error === 10 || data.error === 26) throw new ApiError('lastfm-key-invalid', 'auth');
      throw new ApiError(data.message ?? `Last.fm error ${data.error}`, 'server');
    }
    return data;
  }

  async topArtists(user: string, limit = 100): Promise<ArtistStat[]> {
    const data = await this.call<TopArtists>('user.getTopArtists', { user, period: 'overall', limit: String(limit) });
    // Last.fm joins artists by name, so its IDs are ignored: a different ID for the same artist must
    // not split it. The cost: a namesake that is known only from Last.fm can count as shared taste.
    return list(data.topartists?.artist).map((a) => artist(a.name, Number(a.playcount) || 0));
  }

  async topTracks(user: string, limit = 100): Promise<TrackStat[]> {
    const data = await this.call<TopTracks>('user.getTopTracks', { user, period: 'overall', limit: String(limit) });
    return list(data.toptracks?.track).map((t) => track(t.name, t.artist.name, Number(t.playcount) || 0, t.mbid || undefined));
  }

  /** Recently played tracks, used to know what the user has already heard. */
  async recentTracks(user: string, limit = 200): Promise<TrackStat[]> {
    const data = await this.call<RecentTracks>('user.getRecentTracks', { user, limit: String(limit) });
    return list(data.recenttracks?.track).map((t) => track(t.name, t.artist['#text'] ?? t.artist.name ?? '', 1, t.mbid || undefined));
  }

  async friends(user: string, limit = 50): Promise<string[]> {
    const data = await this.call<Friends>('user.getFriends', { user, limit: String(limit) });
    return list(data.friends?.user).map((u) => u.name);
  }

  async profile(user: string, withRecent = false): Promise<Profile> {
    const [artists, top, recent] = await Promise.all([
      this.topArtists(user),
      this.topTracks(user),
      withRecent ? this.recentTracks(user).catch(() => []) : Promise.resolve([]),
    ]);
    const seen = new Set(top.map((t) => t.key));
    return {
      name: user,
      accounts: [{ source: 'lastfm', user, url: lastfmProfileUrl(user) }],
      artists,
      tracks: [...top, ...recent.filter((t) => !seen.has(t.key))],
    };
  }
}
