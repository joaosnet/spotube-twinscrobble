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

/**
 * Launch options from the URL, used by the TwinScrobble plugin page inside Spotube:
 * `lb=<user>` searches that ListenBrainz user's twin right away, `lang=pt|en` picks the
 * language and `embed=1` shows the compact layout. The plugin puts them after `#`, so the user
 * name never reaches the server; `?lb=` from plugin 0.1.1 still works.
 */
export interface Launch {
  lb?: string;
  lang?: 'pt' | 'en';
  embed: boolean;
}

export function readLaunch(search: string, hash = ''): Launch {
  const params = new URLSearchParams(search);
  new URLSearchParams(hash.replace(/^#/, '')).forEach((value, key) => params.set(key, value));
  const lb = params.get('lb')?.trim();
  const lang = params.get('lang');
  return {
    lb: lb && lb.length <= 64 ? lb : undefined,
    lang: lang === 'pt' || lang === 'en' ? lang : undefined,
    embed: params.get('embed') === '1',
  };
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
