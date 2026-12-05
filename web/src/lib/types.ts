export type Source = 'listenbrainz' | 'lastfm' | 'demo';

export interface ArtistStat {
  name: string;
  /** Normalized name used to match the same artist across services. */
  key: string;
  plays: number;
  mbid?: string;
}

export interface TrackStat {
  title: string;
  artist: string;
  /** Normalized "artist|title". */
  key: string;
  plays: number;
  mbid?: string;
}

export interface Account {
  source: Source;
  user: string;
  url: string;
}

export interface Profile {
  /** Display name, usually the first account's user name. */
  name: string;
  accounts: Account[];
  artists: ArtistStat[];
  tracks: TrackStat[];
}

export interface SharedArtist {
  name: string;
  key: string;
  /** Share of each person's listening, 0..1. */
  mine: number;
  theirs: number;
}

export type TwinMethod = 'listenbrainz-similar-users' | 'lastfm-friends' | 'direct' | 'demo';

export interface Candidate {
  user: string;
  source: Source;
  url: string;
  similarity?: number;
}

export interface TwinResult {
  me: Profile;
  twin: Profile;
  /** 0..100, computed from both artist lists (see match.ts). */
  compatibility: number;
  /** ListenBrainz similarity index between the two users, when available (0..1). */
  listenbrainzSimilarity?: number;
  core?: SharedArtist;
  outlier?: SharedArtist;
  gift?: TrackStat;
  shared: SharedArtist[];
  method: TwinMethod;
  /** Other close matches, best first. */
  candidates: Candidate[];
}
