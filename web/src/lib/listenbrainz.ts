import { ApiError, getJson, type FetchLike } from './http';
import { artist, splitHomonyms, tally, track } from './match';
import type { ArtistStat, Profile, TrackStat } from './types';

export const LB_API = 'https://api.listenbrainz.org';
export const lbProfileUrl = (user: string) => `https://listenbrainz.org/user/${encodeURIComponent(user)}/`;

interface SimilarUsersResponse { payload: { user_name: string; similarity: number }[] }
interface SimilarToResponse { payload: { user_name: string; similarity: number } }
interface ArtistsResponse {
  payload: { artists: { artist_name: string; artist_mbid?: string | null; artist_mbids?: string[]; listen_count: number }[] };
}
interface RecordingsResponse {
  payload: {
    recordings: { track_name: string; artist_name: string; recording_mbid?: string | null; listen_count: number }[];
  };
}
interface ListensResponse {
  payload: {
    listens: {
      track_metadata: {
        track_name: string;
        artist_name: string;
        /** Names as MusicBrainz writes them; absent when the play was not matched. */
        mbid_mapping?: {
          recording_mbid?: string;
          recording_name?: string;
          artists?: { artist_credit_name: string; artist_mbid?: string; join_phrase?: string }[];
        } | null;
      };
    }[];
  };
}
interface CfResponse { payload: { mbids: { recording_mbid: string; score: number }[] } }
type RecordingMetadata = Record<string, { recording?: { name?: string }; artist?: { name?: string } }>;

export class ListenBrainzApi {
  constructor(private readonly fetcher: FetchLike = (u, i) => fetch(u, i)) {}

  private get<T>(path: string) {
    return getJson<T>(this.fetcher, `${LB_API}${path}`);
  }

  async similarUsers(user: string): Promise<{ user: string; similarity: number }[]> {
    const data = await this.get<SimilarUsersResponse>(`/1/user/${encodeURIComponent(user)}/similar-users`);
    return (data?.payload ?? [])
      .map((u) => ({ user: u.user_name, similarity: u.similarity }))
      .sort((a, b) => b.similarity - a.similarity);
  }

  async similarTo(user: string, other: string): Promise<number | undefined> {
    try {
      const data = await this.get<SimilarToResponse>(
        `/1/user/${encodeURIComponent(user)}/similar-to/${encodeURIComponent(other)}`,
      );
      return data?.payload?.similarity;
    } catch (error) {
      if (error instanceof ApiError && error.code === 'not-found') return undefined;
      throw error;
    }
  }

  async topArtists(user: string, count = 100): Promise<ArtistStat[]> {
    const data = await this.get<ArtistsResponse>(
      `/1/stats/user/${encodeURIComponent(user)}/artists?range=all_time&count=${count}`,
    );
    const artists = (data?.payload?.artists ?? []).map((a) =>
      artist(a.artist_name, a.listen_count, a.artist_mbid ?? a.artist_mbids?.[0] ?? undefined),
    );
    return tally(splitHomonyms([artists])[0]);
  }

  async topRecordings(user: string, count = 100): Promise<TrackStat[]> {
    const data = await this.get<RecordingsResponse>(
      `/1/stats/user/${encodeURIComponent(user)}/recordings?range=all_time&count=${count}`,
    );
    return (data?.payload?.recordings ?? []).map((r) =>
      track(r.track_name, r.artist_name, r.listen_count, r.recording_mbid ?? undefined),
    );
  }

  /**
   * Top artists and tracks counted from the last [count] plays (1000 is the API's maximum per
   * request). ListenBrainz can take weeks to compute the all-time statistics of a profile, even
   * when it already lists that profile's similar users.
   */
  async recentTop(user: string, count = 1000): Promise<Pick<Profile, 'artists' | 'tracks'>> {
    const data = await this.get<ListensResponse>(`/1/user/${encodeURIComponent(user)}/listens?count=${count}`);
    const artists: ArtistStat[] = [];
    const tracks: TrackStat[] = [];
    for (const { track_metadata: meta } of data?.payload?.listens ?? []) {
      const credits = meta.mbid_mapping?.artists ?? [];
      const credit = credits.map((a) => a.artist_credit_name + (a.join_phrase ?? '')).join('') || meta.artist_name;
      // Like ListenBrainz's own statistics, a play counts for every credited artist.
      if (credits.length > 0) artists.push(...credits.map((a) => artist(a.artist_credit_name, 1, a.artist_mbid)));
      else artists.push(artist(meta.artist_name, 1));
      tracks.push(track(meta.mbid_mapping?.recording_name ?? meta.track_name, credit, 1, meta.mbid_mapping?.recording_mbid));
    }
    return { artists: tally(splitHomonyms([artists])[0]).slice(0, 100), tracks: tally(tracks).slice(0, 100) };
  }

  /** Collaborative-filtering recommendations for [user], resolved to titles. */
  async recommendations(user: string, count = 25): Promise<TrackStat[]> {
    const data = await this.get<CfResponse>(
      `/1/cf/recommendation/user/${encodeURIComponent(user)}/recording?count=${count}`,
    );
    const mbids = (data?.payload?.mbids ?? []).map((m) => m.recording_mbid).slice(0, count);
    if (mbids.length === 0) return [];
    const meta = await this.get<RecordingMetadata>(
      `/1/metadata/recording/?recording_mbids=${mbids.join(',')}&inc=artist`,
    );
    return mbids.flatMap((mbid, index) => {
      const item = meta?.[mbid];
      const title = item?.recording?.name;
      const artistName = item?.artist?.name;
      return title && artistName ? [track(title, artistName, count - index, mbid)] : [];
    });
  }

  async profile(user: string): Promise<Profile> {
    let [artists, tracks] = await Promise.all([this.topArtists(user), this.topRecordings(user)]);
    // Each list is computed on its own by ListenBrainz, so either one can be missing.
    if (artists.length === 0 || tracks.length === 0) {
      const recent = await this.recentTop(user).catch((error: unknown) => {
        if (artists.length === 0) throw error;
        return { artists, tracks };
      });
      if (artists.length === 0) artists = recent.artists;
      if (tracks.length === 0) tracks = recent.tracks;
    }
    return {
      name: user,
      accounts: [{ source: 'listenbrainz', user, url: lbProfileUrl(user) }],
      artists,
      tracks,
    };
  }
}
