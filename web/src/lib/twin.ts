import { ApiError } from './http';
import { LastfmApi, lastfmProfileUrl } from './lastfm';
import { ListenBrainzApi, lbProfileUrl } from './listenbrainz';
import { compatibility, coreArtist, giftTrack, mergeProfiles, outlierArtist, sharedArtists, splitHomonyms } from './match';
import type { Candidate, Profile, Source, TwinMethod, TwinResult } from './types';

export interface Identity {
  listenbrainz?: string;
  lastfm?: string;
}

export interface Apis {
  lb: ListenBrainzApi;
  lfm: LastfmApi;
}

export interface Other {
  source: Exclude<Source, 'demo'>;
  user: string;
}

export function compare(me: Profile, twin: Profile, method: TwinMethod, extra: Partial<TwinResult> = {}): TwinResult {
  const [mine, theirs] = splitHomonyms([me.artists, twin.artists]);
  const shared = sharedArtists(mine, theirs);
  return {
    me,
    twin,
    compatibility: compatibility(mine, theirs),
    core: coreArtist(shared),
    outlier: outlierArtist(mine, theirs, shared),
    gift: giftTrack(me.tracks, twin.tracks, shared),
    shared: shared.slice(0, 12),
    method,
    candidates: [],
    ...extra,
  };
}

/** Loads and merges my profile from every service I entered (deduplicated). */
export async function loadMe(apis: Apis, id: Identity): Promise<Profile> {
  const parts: Profile[] = [];
  if (id.listenbrainz) parts.push(await apis.lb.profile(id.listenbrainz));
  // Without a Last.fm key, a ListenBrainz user still works: Last.fm is only an extra source.
  if (id.lastfm && (apis.lfm.hasKey || !id.listenbrainz)) parts.push(await apis.lfm.profile(id.lastfm, true));
  if (parts.length === 0) throw new ApiError('no-user', 'not-found');
  return mergeProfiles(id.listenbrainz ?? id.lastfm!, parts);
}

function hasData(profile: Profile) {
  return profile.artists.length > 0;
}

/**
 * Finds the twin. With ListenBrainz: the most similar user from `similar-users`. With Last.fm
 * only: the most compatible friend (Last.fm has no public similar-users list).
 */
export async function findTwin(apis: Apis, id: Identity, pick?: Candidate): Promise<TwinResult> {
  const me = await loadMe(apis, id);
  if (!hasData(me)) throw new ApiError('no-history', 'no-data');

  if (id.listenbrainz) {
    const similar = await apis.lb.similarUsers(id.listenbrainz);
    const candidates: Candidate[] = similar.slice(0, 8).map((s) => ({
      user: s.user,
      source: 'listenbrainz',
      url: lbProfileUrl(s.user),
      similarity: s.similarity,
    }));
    if (candidates.length > 0) {
      const chosen = pick && pick.source === 'listenbrainz' ? pick : candidates[0];
      const twin = await apis.lb.profile(chosen.user);
      const result = compare(me, twin, 'listenbrainz-similar-users', {
        listenbrainzSimilarity: chosen.similarity,
        candidates,
      });
      if (!result.gift) {
        const recs = await apis.lb.recommendations(id.listenbrainz).catch(() => []);
        result.gift = giftTrack(me.tracks, recs);
      }
      return result;
    }
    if (!id.lastfm || !apis.lfm.hasKey) throw new ApiError('no-similar-users', 'no-data');
  }

  const friends = await apis.lfm.friends(id.lastfm!);
  if (friends.length === 0) throw new ApiError('no-friends', 'no-data');
  const scored: { user: string; score: number }[] = [];
  for (const friend of friends.slice(0, 20)) {
    const artists = await apis.lfm.topArtists(friend, 100).catch(() => []);
    const [mine, theirs] = splitHomonyms([me.artists, artists]);
    scored.push({ user: friend, score: compatibility(mine, theirs) });
  }
  scored.sort((a, b) => b.score - a.score);
  const candidates: Candidate[] = scored.map((s) => ({
    user: s.user,
    source: 'lastfm',
    url: lastfmProfileUrl(s.user),
    similarity: s.score / 100,
  }));
  const chosen = pick && pick.source === 'lastfm' ? pick : candidates[0];
  const twin = await apis.lfm.profile(chosen.user);
  return compare(me, twin, 'lastfm-friends', { candidates });
}

/** Compares me with one specific person (invite link or "compare with a friend"). */
export async function compareWith(apis: Apis, id: Identity, other: Other): Promise<TwinResult> {
  const me = await loadMe(apis, id);
  if (!hasData(me)) throw new ApiError('no-history', 'no-data');
  const twin = other.source === 'listenbrainz' ? await apis.lb.profile(other.user) : await apis.lfm.profile(other.user);
  if (!hasData(twin)) throw new ApiError('other-no-history', 'no-data');
  const similarity =
    other.source === 'listenbrainz' && id.listenbrainz
      ? await apis.lb.similarTo(id.listenbrainz, other.user).catch(() => undefined)
      : undefined;
  return compare(me, twin, 'direct', { listenbrainzSimilarity: similarity });
}
