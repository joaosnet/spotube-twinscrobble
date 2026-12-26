import { describe, expect, it } from 'vitest';
import {
  artist,
  compatibility,
  coreArtist,
  giftTrack,
  mergeProfiles,
  mergeStats,
  normalizeName,
  outlierArtist,
  sharedArtists,
  splitHomonyms,
  track,
} from '../../src/lib/match';
import { compare } from '../../src/lib/twin';
import type { Profile } from '../../src/lib/types';

describe('normalizeName', () => {
  it('matches the same artist across services', () => {
    expect(normalizeName('Björk')).toBe(normalizeName('bjork'));
    expect(normalizeName('The Beatles')).toBe(normalizeName('beatles'));
    expect(normalizeName('Simon & Garfunkel')).toBe(normalizeName('Simon and Garfunkel'));
    expect(normalizeName('  Os  Mutantes! ')).toBe('os mutantes');
    expect(normalizeName('Caetano Veloso')).not.toBe(normalizeName('Caetano'));
  });
});

describe('deduplication ListenBrainz + Last.fm', () => {
  it('merges the same artist once and keeps the larger count instead of summing', () => {
    const lb = [artist('Björk', 100), artist('Radiohead', 50)];
    const lfm = [artist('bjork', 120, 'mbid-bjork'), artist('Tim Maia', 30)];
    const merged = mergeStats([lb, lfm]);
    expect(merged.map((a) => a.key)).toEqual(['bjork', 'radiohead', 'tim maia']);
    expect(merged[0].plays).toBe(120);
    expect(merged[0].mbid).toBe('mbid-bjork');
  });

  it('merges tracks by artist and title', () => {
    const merged = mergeStats([[track('Sozinho', 'Caetano Veloso', 3)], [track('sozinho', 'CAETANO VELOSO', 5)]]);
    expect(merged).toHaveLength(1);
    expect(merged[0].plays).toBe(5);
  });

  it('merges whole profiles and keeps both accounts', () => {
    const a: Profile = { name: 'x', accounts: [{ source: 'listenbrainz', user: 'x', url: '' }], artists: [artist('A', 1)], tracks: [] };
    const b: Profile = { name: 'x', accounts: [{ source: 'lastfm', user: 'x', url: '' }], artists: [artist('a', 4)], tracks: [] };
    const merged = mergeProfiles('x', [a, b]);
    expect(merged.accounts).toHaveLength(2);
    expect(merged.artists).toEqual([expect.objectContaining({ key: 'a', plays: 4 })]);
  });
});

describe('artists with the same name', () => {
  const profile = (artists: Profile['artists'], tracks: Profile['tracks'] = []): Profile => ({ name: 'x', accounts: [], artists, tracks });

  it('are split by ID, and plays without an ID go to the most played one', () => {
    const [a, b] = splitHomonyms([[artist('Nirvana', 9, 'us'), artist('Nirvana', 2, 'uk')], [artist('nirvana', 4), artist('Björk', 1, 'b')]]);
    expect(a.map((x) => x.key)).toEqual(['nirvana#us', 'nirvana#uk']);
    expect(b.map((x) => x.key)).toEqual(['nirvana#us', 'bjork']);
  });

  it('stay apart when the services are merged', () => {
    const merged = mergeProfiles('x', [profile([artist('Nirvana', 9, 'us'), artist('Nirvana', 2, 'uk')]), profile([artist('nirvana', 12)])]);
    expect(merged.artists.map((a) => [a.mbid, a.plays])).toEqual([['us', 12], ['uk', 2]]);
  });

  it('are not shared taste', () => {
    const song = track('Rainbow Chaser', 'Nirvana', 3);
    const different = compare(profile([artist('Nirvana', 9, 'us')]), profile([artist('Nirvana', 5, 'uk')], [song]), 'direct');
    expect(different.shared).toEqual([]);
    expect(different.compatibility).toBe(0);
    const me = profile([artist('Nirvana', 9, 'us'), artist('Nirvana', 1, 'uk')]);
    const both = compare(me, profile([artist('Nirvana', 5, 'uk')], [track('Hit', 'Stranger', 9), song]), 'direct');
    expect(both.shared).toHaveLength(1);
    expect(both.gift?.title).toBe('Rainbow Chaser');
  });

  it('cannot be told apart when one side has no ID, as on Last.fm (accepted approximation)', () => {
    const mixed = compare(profile([artist('Nirvana', 9, 'us')]), profile([artist('Nirvana', 5)]), 'direct');
    expect(mixed.shared).toHaveLength(1);
  });
});

describe('compatibility', () => {
  it('is 100 for identical tastes and 0 for disjoint ones', () => {
    const a = [artist('A', 10), artist('B', 5)];
    expect(compatibility(a, a)).toBe(100);
    expect(compatibility(a, [artist('C', 10)])).toBe(0);
    expect(compatibility([], a)).toBe(0);
  });

  it('grows with overlap', () => {
    const me = [artist('A', 50), artist('B', 30), artist('C', 10)];
    const close = [artist('A', 40), artist('B', 20), artist('D', 10)];
    const far = [artist('C', 5), artist('E', 90), artist('F', 70)];
    expect(compatibility(me, close)).toBeGreaterThan(compatibility(me, far));
  });
});

describe('core and outlier artists', () => {
  const me = [artist('Core', 500), artist('Mine Only', 400), artist('Middle', 100), artist('Deep Cut', 3)];
  const twin = [artist('Core', 300), artist('Middle', 90), artist('Theirs Only', 80), artist('Deep Cut', 2)];
  const shared = sharedArtists(me, twin);

  it('finds shared artists only', () => {
    expect(shared.map((s) => s.name).sort()).toEqual(['Core', 'Deep Cut', 'Middle']);
  });

  it('core is the artist strongest for both', () => {
    expect(coreArtist(shared)?.name).toBe('Core');
  });

  it('outlier is the shared artist deepest in both lists', () => {
    expect(outlierArtist(me, twin, shared)?.name).toBe('Deep Cut');
  });

  it('outlier uses popularity when known', () => {
    const popularity = new Map([['middle', 10], ['deep cut', 9000]]);
    expect(outlierArtist(me, twin, shared, popularity)?.name).toBe('Middle');
  });

  it('has no outlier when only one artist is shared', () => {
    const one = sharedArtists([artist('A', 1)], [artist('A', 1)]);
    expect(outlierArtist([artist('A', 1)], [artist('A', 1)], one)).toBeUndefined();
  });
});

describe('gift track', () => {
  it("picks the twin's most played track I have not heard, preferring shared artists", () => {
    const mine = [track('Known', 'Core', 9)];
    const theirs = [track('Known', 'Core', 50), track('Big Hit', 'Stranger', 40), track('Bridge', 'Core', 20)];
    const shared = sharedArtists([artist('Core', 1)], [artist('Core', 1)]);
    expect(giftTrack(mine, theirs, shared)?.title).toBe('Bridge');
    expect(giftTrack(mine, theirs)?.title).toBe('Big Hit');
    expect(giftTrack(theirs, theirs)).toBeUndefined();
  });
});
