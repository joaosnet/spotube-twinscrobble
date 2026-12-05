import type { Other } from './twin';

const PREFIX: Record<Other['source'], string> = { listenbrainz: 'lb', lastfm: 'lfm' };

/** Link a friend can open to compare their taste with [inviter]. */
export function inviteLink(base: string, inviter: Other): string {
  const url = new URL(base);
  url.search = '';
  url.hash = '';
  url.searchParams.set('with', `${PREFIX[inviter.source]}:${inviter.user}`);
  return url.toString();
}

/** Reads `?with=lb:user` or `?with=lfm:user`. */
export function readInvite(search: string): Other | undefined {
  const value = new URLSearchParams(search).get('with');
  if (!value) return undefined;
  const separator = value.indexOf(':');
  if (separator <= 0) return undefined;
  const prefix = value.slice(0, separator);
  const user = value.slice(separator + 1).trim();
  if (!user || user.length > 64) return undefined;
  if (prefix === 'lb') return { source: 'listenbrainz', user };
  if (prefix === 'lfm') return { source: 'lastfm', user };
  return undefined;
}
