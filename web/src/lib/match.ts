import type { ArtistStat, Profile, SharedArtist, TrackStat } from './types';

/**
 * Normalizes an artist or track name so the same thing matches across ListenBrainz and Last.fm:
 * accents removed, case folded, "&" → "and", a leading "The " dropped, punctuation removed.
 */
export function normalizeName(value: string): string {
  return value
    .normalize('NFKD')
    .replace(/\p{M}+/gu, '')
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/^\s*the\s+/, '')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

export function trackKey(artist: string, title: string): string {
  return `${normalizeName(artist)}|${normalizeName(title)}`;
}

export function artist(name: string, plays: number, mbid?: string): ArtistStat {
  return { name, key: normalizeName(name), plays, ...(mbid ? { mbid } : {}) };
}

export function track(title: string, artistName: string, plays: number, mbid?: string): TrackStat {
  return { title, artist: artistName, key: trackKey(artistName, title), plays, ...(mbid ? { mbid } : {}) };
}

/**
 * Tells artists with the same name apart. When a name has more than one MusicBrainz ID across
 * [lists], each ID gets its own key; plays without an ID go to the most played one. Every other
 * artist keeps the plain name, which also matches services that have no IDs. Compare only lists
 * that were split together.
 */
export function splitHomonyms(lists: ArtistStat[][]): ArtistStat[][] {
  const playsById = new Map<string, Map<string, number>>();
  for (const { name, plays, mbid } of lists.flat()) {
    if (!mbid) continue;
    const ids = playsById.get(normalizeName(name)) ?? new Map<string, number>();
    playsById.set(normalizeName(name), ids.set(mbid, (ids.get(mbid) ?? 0) + plays));
  }
  return lists.map((list) =>
    list.map((item) => {
      const base = normalizeName(item.name);
      const ids = playsById.get(base);
      if (!ids || ids.size < 2) return { ...item, key: base };
      const main = [...ids].reduce((best, next) => (next[1] > best[1] ? next : best))[0];
      return { ...item, key: `${base}#${item.mbid ?? main}` };
    }),
  );
}

/** Adds up the plays of repeated items, most played first. */
export function tally<T extends { key: string; plays: number; mbid?: string }>(items: T[]): T[] {
  const byKey = new Map<string, T>();
  for (const item of items) {
    if (!item.key) continue;
    const seen = byKey.get(item.key);
    if (!seen) byKey.set(item.key, { ...item });
    else {
      seen.plays += item.plays;
      seen.mbid ??= item.mbid;
    }
  }
  return [...byKey.values()].sort((a, b) => b.plays - a.plays);
}

/**
 * Merges the same person's lists from several services. The same plays usually reach both
 * services (dual scrobbling), so counts are not added: the larger count wins.
 */
export function mergeStats<T extends { key: string; plays: number; mbid?: string }>(lists: T[][]): T[] {
  const byKey = new Map<string, T>();
  for (const list of lists) {
    for (const item of list) {
      if (!item.key) continue;
      const existing = byKey.get(item.key);
      if (!existing) {
        byKey.set(item.key, { ...item });
      } else {
        const winner = item.plays > existing.plays ? { ...item } : existing;
        winner.mbid = existing.mbid ?? item.mbid;
        byKey.set(item.key, winner);
      }
    }
  }
  return [...byKey.values()].sort((a, b) => b.plays - a.plays);
}

function shares(artists: ArtistStat[]): Map<string, number> {
  const total = artists.reduce((sum, a) => sum + Math.max(0, a.plays), 0);
  const map = new Map<string, number>();
  if (total <= 0) return map;
  for (const a of artists) map.set(a.key, Math.max(0, a.plays) / total);
  return map;
}

/**
 * Compatibility 0..100: cosine similarity of the two artist lists, using log-scaled play counts
 * so one heavily played artist does not dominate.
 */
export function compatibility(a: ArtistStat[], b: ArtistStat[]): number {
  const va = new Map(a.map((x) => [x.key, Math.log1p(Math.max(0, x.plays))]));
  const vb = new Map(b.map((x) => [x.key, Math.log1p(Math.max(0, x.plays))]));
  let dot = 0;
  for (const [key, value] of va) dot += value * (vb.get(key) ?? 0);
  const norm = (v: Map<string, number>) => Math.sqrt([...v.values()].reduce((s, x) => s + x * x, 0));
  const denominator = norm(va) * norm(vb);
  if (denominator === 0) return 0;
  return Math.round((dot / denominator) * 100);
}

/** Artists both people listen to, strongest shared taste first. */
export function sharedArtists(mine: ArtistStat[], theirs: ArtistStat[]): SharedArtist[] {
  const myShares = shares(mine);
  const theirShares = shares(theirs);
  const names = new Map(mine.map((a) => [a.key, a.name]));
  const result: SharedArtist[] = [];
  for (const [key, share] of myShares) {
    const other = theirShares.get(key);
    if (other === undefined) continue;
    result.push({ key, name: names.get(key) ?? key, mine: share, theirs: other });
  }
  return result.sort((x, y) => Math.min(y.mine, y.theirs) - Math.min(x.mine, x.theirs) || y.mine + y.theirs - (x.mine + x.theirs));
}

/** The core of the shared taste: the shared artist that is strongest for both (max of the min share). */
export function coreArtist(shared: SharedArtist[]): SharedArtist | undefined {
  return shared[0];
}

/**
 * The shared outlier: an artist both people listen to that sits far from the top of both lists.
 * When a popularity map (listeners per artist key) is known, the least popular shared artist wins.
 */
export function outlierArtist(
  mine: ArtistStat[],
  theirs: ArtistStat[],
  shared: SharedArtist[],
  popularity?: Map<string, number>,
): SharedArtist | undefined {
  const candidates = shared.slice(1);
  if (candidates.length === 0) return undefined;
  if (popularity && candidates.some((c) => popularity.has(c.key))) {
    const known = candidates.filter((c) => popularity.has(c.key));
    return known.reduce((best, c) => (popularity.get(c.key)! < popularity.get(best.key)! ? c : best));
  }
  const rank = (list: ArtistStat[]) => new Map(list.map((a, i) => [a.key, i / Math.max(1, list.length - 1)]));
  const myRank = rank(mine);
  const theirRank = rank(theirs);
  const depth = (c: SharedArtist) => Math.min(myRank.get(c.key) ?? 0, theirRank.get(c.key) ?? 0);
  return candidates.reduce((best, c) => (depth(c) > depth(best) ? c : best));
}

/**
 * The "gift": the twin's most played track that I have not listened to. Tracks by artists we
 * share come first, so the gift feels like a bridge between both repertoires.
 */
export function giftTrack(myTracks: TrackStat[], twinTracks: TrackStat[], shared: SharedArtist[] = []): TrackStat | undefined {
  const heard = new Set(myTracks.map((t) => t.key));
  const sharedKeys = new Set(shared.map((s) => normalizeName(s.name)));
  const unheard = [...twinTracks].sort((a, b) => b.plays - a.plays).filter((t) => !heard.has(t.key));
  return unheard.find((t) => sharedKeys.has(normalizeName(t.artist))) ?? unheard[0];
}

export function mergeProfiles(name: string, profiles: Profile[]): Profile {
  return {
    name,
    accounts: profiles.flatMap((p) => p.accounts),
    artists: mergeStats(splitHomonyms(profiles.map((p) => p.artists))),
    tracks: mergeStats(profiles.map((p) => p.tracks)),
  };
}
