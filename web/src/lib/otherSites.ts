/**
 * Other sites that compare music taste or find people with similar taste.
 * Checked by hand in December 2026; re-check before changing a URL.
 * Only plain links: no logos, scripts or tracking from these sites (the build CSP allows 'self' only).
 */
export type OtherSiteId = 'listenbrainz' | 'lastfm' | 'listenlab' | 'musictaste' | 'blend';

export interface OtherSite {
  id: OtherSiteId;
  name: string;
  href: string;
}

const enc = encodeURIComponent;

export function otherSites(user: { listenbrainz?: string; lastfm?: string }): OtherSite[] {
  const lb = user.listenbrainz?.trim();
  const lfm = user.lastfm?.trim();
  return [
    // The profile page has a "Similar Users" list.
    { id: 'listenbrainz', name: 'ListenBrainz', href: lb ? `https://listenbrainz.org/user/${enc(lb)}/` : 'https://listenbrainz.org/' },
    { id: 'lastfm', name: 'Last.fm Neighbours', href: lfm ? `https://www.last.fm/user/${enc(lfm)}/neighbours` : 'https://www.last.fm/' },
    { id: 'listenlab', name: 'ListenLab Chemistry Test', href: 'https://listenlab.fm/compare/make' },
    { id: 'musictaste', name: 'musictaste.space', href: 'https://musictaste.space/' },
    { id: 'blend', name: 'Spotify Blend', href: 'https://support.spotify.com/us/article/social-recommendations-in-playlists/' },
  ];
}
