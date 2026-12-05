import { useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { dictionaries, errorMessage, initialLang, type Lang } from './i18n';
import { cardModel, downloadBlob, renderCardPng, safeFileName } from './lib/card';
import { demoResult } from './lib/demo';
import { ApiError } from './lib/http';
import { inviteLink, readInvite, readLaunch } from './lib/invite';
import { LastfmApi } from './lib/lastfm';
import { otherSites } from './lib/otherSites';
import { ListenBrainzApi } from './lib/listenbrainz';
import { compareWith, findTwin, type Identity, type Other } from './lib/twin';
import type { Candidate, TwinResult } from './lib/types';

type Mode = 'find' | 'compare';
type Status =
  | { kind: 'idle' }
  | { kind: 'loading'; previous?: TwinResult }
  | { kind: 'error'; message: string; transient?: boolean; previous?: TwinResult }
  | { kind: 'done'; result: TwinResult; note?: string; auto?: boolean };

// Feedback goes to GitHub issue forms (.github/ISSUE_TEMPLATE): no backend and nothing collected by the site.
const REPO_URL = 'https://github.com/joaosnet/spotube-twinscrobble';
const FEEDBACK_URL = `${REPO_URL}/issues/new?template=feedback.yml`;
const BUG_URL = `${REPO_URL}/issues/new?template=bug_report.yml`;

const BUILD_LASTFM_KEY =(import.meta.env.VITE_LASTFM_API_KEY as string | undefined) ?? '';
const store = {
  // localStorage can be missing or throw (blocked storage, some private modes): never break the app for it.
  get: (key: string) => { try { return localStorage.getItem(key); } catch { return null; } },
  set: (key: string, value: string) => { try { localStorage.setItem(key, value); } catch { /* ignore */ } },
};

const SERVICE_NAME = { listenbrainz: 'ListenBrainz', lastfm: 'Last.fm', demo: 'Demo' } as const;

export default function App() {
  const launch = useMemo(() => readLaunch(window.location.search, window.location.hash), []);
  const [lang, setLang] = useState<Lang>(() => launch.lang ?? initialLang());
  const t = dictionaries[lang];
  const invite = useMemo(() => readInvite(window.location.search), []);
  const [mode, setMode] = useState<Mode>(invite ? 'compare' : 'find');
  const [lbUser, setLbUser] = useState(() => launch.lb ?? store.get('twin.lb') ?? '');
  const [lfmUser, setLfmUser] = useState(() => store.get('twin.lfm') ?? '');
  const [other, setOther] = useState<Other>(invite ?? { source: 'listenbrainz', user: '' });
  const [lastfmKey, setLastfmKey] = useState(() => store.get('twin.lastfmKey') ?? '');
  const [keyDraft, setKeyDraft] = useState(lastfmKey);
  const [keySaved, setKeySaved] = useState(false);
  const [status, setStatus] = useState<Status>({ kind: 'idle' });
  const ids = { lb: useId(), lfm: useId(), other: useId(), key: useId(), hint: useId() };

  useEffect(() => {
    document.documentElement.lang = lang === 'pt' ? 'pt-BR' : 'en';
    document.title = t.appName;
    store.set('twin.lang', lang);
  }, [lang, t.appName]);

  const apis = useMemo(
    () => ({ lb: new ListenBrainzApi(), lfm: new LastfmApi(BUILD_LASTFM_KEY || lastfmKey) }),
    [lastfmKey],
  );

  // Opened from the plugin page with ?lb=<user>: compact layout and search right away (once).
  // Until the user asks for the form, a short panel stands in its place, so the answer, or the
  // reason there is none, is the first thing on a small screen.
  const [quick, setQuick] = useState(Boolean(launch.lb) && !invite);
  const launchSearch = (auto: boolean) => run(() => findTwin(apis, { listenbrainz: launch.lb }), undefined, auto);
  const launched = useRef(false);
  useEffect(() => {
    document.documentElement.classList.toggle('embed', launch.embed);
    if (launched.current || !launch.lb || invite) return;
    launched.current = true;
    void launchSearch(true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // "Search another user" swaps the short panel for the form: the focus goes to the field to change.
  const lbInput = useRef<HTMLInputElement>(null);
  const focusForm = useRef(false);
  useEffect(() => {
    if (quick || !focusForm.current) return;
    focusForm.current = false;
    lbInput.current?.focus();
    lbInput.current?.select();
  }, [quick]);
  function openForm() {
    focusForm.current = true;
    setQuick(false);
    setStatus({ kind: 'idle' });
  }

  const identity = (): Identity => ({
    listenbrainz: lbUser.trim() || undefined,
    lastfm: lfmUser.trim() || undefined,
  });

  async function run(task: () => Promise<TwinResult>, previous?: TwinResult, auto = false) {
    setStatus({ kind: 'loading', previous });
    const skippedLastfm = Boolean(lfmUser.trim() && lbUser.trim() && !apis.lfm.hasKey);
    try {
      setStatus({ kind: 'done', result: await task(), note: skippedLastfm ? t.lfmSkipped : undefined, auto });
    } catch (error) {
      // Another try can help, unless the answer was "no such user" or "no data yet".
      const transient = !(error instanceof ApiError) || !['not-found', 'no-data'].includes(error.code);
      setStatus({ kind: 'error', message: errorMessage(t, error), transient, previous });
    }
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const id = identity();
    if (!id.listenbrainz && !id.lastfm) {
      setStatus({ kind: 'error', message: t.errors['no-user'] });
      return;
    }
    store.set('twin.lb', id.listenbrainz ?? '');
    store.set('twin.lfm', id.lastfm ?? '');
    if (mode === 'compare') {
      if (!other.user.trim()) {
        setStatus({ kind: 'error', message: t.errors['no-user'] });
        return;
      }
      void run(() => compareWith(apis, id, { ...other, user: other.user.trim() }));
    } else {
      void run(() => findTwin(apis, id));
    }
  }

  function pickCandidate(candidate: Candidate) {
    if (candidate.source === 'demo' || status.kind !== 'done') return;
    // Keep the current result on screen while the other candidate loads.
    void run(() => findTwin(apis, identity(), candidate), status.result);
  }

  const needsKey = !BUILD_LASTFM_KEY;
  const shown = status.kind === 'done' ? status.result : status.kind !== 'idle' ? status.previous : undefined;
  // ListenBrainz is the main path; the Last.fm block opens only when someone already uses it.
  const lastfmOpen = Boolean(lfmUser || lastfmKey || BUILD_LASTFM_KEY || invite?.source === 'lastfm');

  return (
    <div className="page">
      <header className="top">
        <div className="brand">
          <span className="logo" aria-hidden="true" />
          <span>{t.appName}</span>
        </div>
        <button type="button" className="ghost" onClick={() => setLang(lang === 'pt' ? 'en' : 'pt')} aria-label={t.switchLangLabel}>
          {t.switchLang}
        </button>
      </header>

      <main>
        {!shown && quick && (
          <Launch
            t={t}
            user={launch.lb ?? ''}
            error={status.kind === 'error' ? status : undefined}
            onRetry={() => void launchSearch(false)}
            onDemo={() => setStatus({ kind: 'done', result: demoResult() })}
            onForm={openForm}
          />
        )}

        {!shown && !quick && (
          <section className="intro" aria-labelledby="title">
            <h1 id="title">{t.appName}</h1>
            <p className="lead">{t.tagline}</p>

            {invite && <p className="banner">{t.invitedBy(invite.user)}</p>}

            <form onSubmit={onSubmit} aria-labelledby="title" noValidate>
              <fieldset className="modes">
                <legend className="visually-hidden">{t.modeFind} / {t.modeCompare}</legend>
                {(['find', 'compare'] as const).map((m) => (
                  <label key={m} className="mode">
                    <input type="radio" name="mode" value={m} checked={mode === m} onChange={() => setMode(m)} />
                    <span>{m === 'find' ? t.modeFind : t.modeCompare}</span>
                  </label>
                ))}
              </fieldset>

              <fieldset>
                <legend>{t.yourAccounts}</legend>
                <p className="hint" id={ids.hint}>{t.accountsHint}</p>
                <div className="field">
                  <label htmlFor={ids.lb}>{t.lbUser}</label>
                  <input id={ids.lb} name="listenbrainz" ref={lbInput} value={lbUser} onChange={(e) => setLbUser(e.target.value)}
                    autoComplete="off" autoCorrect="off" autoCapitalize="none" spellCheck={false} aria-describedby={ids.hint} />
                </div>
                <details className="settings" open={lastfmOpen}>
                  <summary>{t.lastfmOptional}</summary>
                  {needsKey && (
                    <p className="hint">
                      {t.lastfmProHint} <a href="https://listenbrainz.org/settings/import/" target="_blank" rel="noreferrer">{t.lastfmImportLink}</a>
                    </p>
                  )}
                  <div className="field">
                    <label htmlFor={ids.lfm}>{t.lfmUser}</label>
                    <input id={ids.lfm} name="lastfm" value={lfmUser} onChange={(e) => setLfmUser(e.target.value)}
                      autoComplete="off" autoCorrect="off" autoCapitalize="none" spellCheck={false} />
                  </div>
                  {needsKey && (
                    <div className="field">
                      <label htmlFor={ids.key}>{t.settings}</label>
                      <input id={ids.key} value={keyDraft} onChange={(e) => { setKeyDraft(e.target.value); setKeySaved(false); }}
                        autoComplete="off" autoCorrect="off" autoCapitalize="none" spellCheck={false} aria-describedby={`${ids.key}-hint`} />
                      <p className="hint" id={`${ids.key}-hint`}>
                        {t.settingsHint} <a href="https://www.last.fm/api/account/create" target="_blank" rel="noreferrer">{t.settingsLink}</a>
                      </p>
                      <button type="button" className="secondary"
                        onClick={() => { store.set('twin.lastfmKey', keyDraft.trim()); setLastfmKey(keyDraft.trim()); setKeySaved(true); }}>
                        {t.save}
                      </button>
                      <span role="status" className="saved">{keySaved ? t.saved : ''}</span>
                    </div>
                  )}
                </details>
              </fieldset>

              {mode === 'compare' && (
                <fieldset>
                  <legend>{t.otherPerson}</legend>
                  <div className="row">
                    <div className="field narrow">
                      <label htmlFor={`${ids.other}-svc`}>{t.otherService}</label>
                      <select id={`${ids.other}-svc`} value={other.source}
                        onChange={(e) => setOther({ ...other, source: e.target.value as Other['source'] })}>
                        <option value="listenbrainz">ListenBrainz</option>
                        <option value="lastfm">Last.fm</option>
                      </select>
                    </div>
                    <div className="field grow">
                      <label htmlFor={ids.other}>{t.otherUser}</label>
                      <input id={ids.other} name="other" value={other.user} onChange={(e) => setOther({ ...other, user: e.target.value })}
                        autoComplete="off" autoCorrect="off" autoCapitalize="none" spellCheck={false} />
                    </div>
                  </div>
                </fieldset>
              )}

              <div className="actions">
                <button type="submit" className="primary" disabled={status.kind === 'loading'}>
                  {status.kind === 'loading' ? t.loading : mode === 'find' ? t.find : t.compare}
                </button>
                <button type="button" className="secondary" onClick={() => setStatus({ kind: 'done', result: demoResult() })}>
                  {t.demo}
                </button>
              </div>

              <div role="status" aria-live="polite" className="status">
                {status.kind === 'loading' ? t.loading : ''}
              </div>
              {status.kind === 'error' && <p role="alert" className="error">{status.message}</p>}
            </form>

          </section>
        )}

        {shown && (
          <Result
            result={shown}
            lang={lang}
            loading={status.kind === 'loading'}
            message={status.kind === 'error' ? status.message : status.kind === 'done' ? status.note : undefined}
            moveFocus={!(status.kind === 'done' && status.auto)}
            onPick={pickCandidate}
            onReset={() => { setQuick(false); setStatus({ kind: 'idle' }); }}
          />
        )}
      </main>

      <OtherWays t={t} listenbrainz={lbUser} lastfm={lfmUser} />

      <footer className="bottom">
        <a href="https://github.com/joaosnet/spotube-twinscrobble" target="_blank" rel="noreferrer">spotube-twinscrobble</a>
        <span> · </span>
        <a href={FEEDBACK_URL} target="_blank" rel="noreferrer" aria-label={`${t.feedback} ${t.newTab}`}>{t.feedback}</a>
        <span> · </span>
        <a href={BUG_URL} target="_blank" rel="noreferrer" aria-label={`${t.reportBug} ${t.newTab}`}>{t.reportBug}</a>
        <span className="hint"> · {t.feedbackHint}</span>
      </footer>
    </div>
  );
}

/** Stands in for the form when the page opens with ?lb=: who is being searched and, on failure, why and what to do. */
function Launch({ t, user, error, onRetry, onDemo, onForm }: {
  t: (typeof dictionaries)[Lang];
  user: string;
  error?: { message: string; transient?: boolean };
  onRetry: () => void;
  onDemo: () => void;
  onForm: () => void;
}) {
  // The filled button is the one that helps now: another try after a connection problem, the example otherwise.
  const retry = <button type="button" className={error?.transient ? 'primary' : 'secondary'} onClick={onRetry}>{t.retry}</button>;
  const demo = <button type="button" className={error?.transient ? 'secondary' : 'primary'} onClick={onDemo}>{t.demo}</button>;
  return (
    <section className="intro launch" aria-labelledby="title">
      <h1 id="title">{t.appName}</h1>
      <p className="method">ListenBrainz · @{user}</p>
      {error ? (
        <>
          <p role="alert" className="error">{error.message}</p>
          <div className="actions">
            {error.transient ? <>{retry}{demo}</> : <>{demo}{retry}</>}
            <button type="button" className="ghost" onClick={onForm}>{t.otherSearch}</button>
          </div>
        </>
      ) : (
        <p role="status" className="lead">{t.loading}</p>
      )}
    </section>
  );
}

function OtherWays({ t, listenbrainz, lastfm }: { t: (typeof dictionaries)[Lang]; listenbrainz: string; lastfm: string }) {
  return (
    <aside className="other-ways" aria-labelledby="other-ways-title">
      <h2 id="other-ways-title">{t.otherWaysTitle}</h2>
      <ul>
        {otherSites({ listenbrainz, lastfm }).map((site) => (
          <li key={site.id}>
            <a href={site.href} target="_blank" rel="noreferrer">
              {site.name}
              <span aria-hidden="true" className="ext">↗</span>
              {' '}<span className="visually-hidden">{t.newTab}</span>
            </a>
            <span className="what">{t.otherWays[site.id]}</span>
          </li>
        ))}
      </ul>
    </aside>
  );
}

function Result({ result, lang, loading, message, moveFocus, onPick, onReset }: {
  result: TwinResult;
  lang: Lang;
  loading: boolean;
  message?: string;
  moveFocus: boolean;
  onPick: (c: Candidate) => void;
  onReset: () => void;
}) {
  const t = dictionaries[lang];
  const [busy, setBusy] = useState(false);
  const [note, setNote] = useState('');
  const headingRef = useRef<HTMLHeadingElement>(null);
  // New result: bring it into view and move focus to it (keyboard and screen-reader users land on it).
  // Not for the search the page starts by itself: inside the plugin's tab that would pull the focus into the frame.
  useEffect(() => {
    if (moveFocus) headingRef.current?.focus({ preventScroll: true });
    window.scrollTo({ top: 0 });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [result]);
  const twinAccount = result.twin.accounts[0];
  const myAccount = result.me.accounts.find((a) => a.source !== 'demo');
  const method = { 'listenbrainz-similar-users': t.methodLb, 'lastfm-friends': t.methodLfm, direct: t.methodDirect, demo: t.methodDemo }[result.method];

  async function download() {
    setBusy(true);
    try {
      const blob = await renderCardPng(cardModel(result, t));
      downloadBlob(blob, `gemeo-musical-${safeFileName(result.twin.name)}.png`);
    } finally {
      setBusy(false);
    }
  }

  async function copyInvite() {
    if (!myAccount || myAccount.source === 'demo') return;
    const link = inviteLink(window.location.href, { source: myAccount.source, user: myAccount.user });
    try {
      await navigator.clipboard.writeText(link);
      setNote(t.inviteCopied);
    } catch {
      setNote(`${t.inviteHint}: ${link}`);
    }
  }

  return (
    <section className="result" aria-labelledby="result-title" aria-busy={loading}>
      <p className="method">{method}</p>
      {result.method === 'demo' && <p className="banner">{t.demoNote}</p>}
      <div role="status" aria-live="polite" className="status">{loading ? t.loading : ''}</div>
      {message && <p role="alert" className="banner">{message}</p>}

      <article className="twin-card" data-testid="twin-card">
        <h2 id="result-title" className="eyebrow" tabIndex={-1} ref={headingRef}>{t.resultTitle}</h2>
        <p className="score"><span data-testid="compatibility">{result.compatibility}%</span> <small>{t.compatibility}</small></p>
        <p className="pair">
          @{result.me.name} <span aria-hidden="true">×</span> <strong>@{result.twin.name}</strong>
        </p>
        {result.listenbrainzSimilarity !== undefined && (
          <p className="hint">{t.lbIndex(result.listenbrainzSimilarity.toFixed(2))}</p>
        )}
        {twinAccount && twinAccount.source !== 'demo' && (
          <p><a href={twinAccount.url} target="_blank" rel="noreferrer">{t.profile(SERVICE_NAME[twinAccount.source])}</a></p>
        )}
      </article>

      <div className="highlights">
        <article className="highlight">
          <h3>{t.core}</h3>
          <p className="value" data-testid="core">{result.core?.name ?? t.none}</p>
          <p className="hint">{t.coreHint}</p>
        </article>
        <article className="highlight">
          <h3>{t.outlier}</h3>
          <p className="value" data-testid="outlier">{result.outlier?.name ?? t.none}</p>
          <p className="hint">{t.outlierHint}</p>
        </article>
        <article className="highlight">
          <h3>{t.gift}</h3>
          <p className="value" data-testid="gift">{result.gift ? `${result.gift.title}` : t.none}</p>
          {result.gift && <p className="sub">{result.gift.artist}</p>}
          <p className="hint">{t.giftHint}</p>
        </article>
      </div>

      <div className="actions">
        <button type="button" className="primary" onClick={download} disabled={busy}>{busy ? t.generating : t.downloadPng}</button>
        {myAccount && <button type="button" className="secondary" onClick={copyInvite}>{t.invite}</button>}
        <button type="button" className="ghost" onClick={onReset}>{t.startOver}</button>
      </div>
      <p role="status" className="status">{note}</p>
      <p className="hint feedback-ask">
        {t.feedbackAsk}{' '}
        <a href={FEEDBACK_URL} target="_blank" rel="noreferrer" aria-label={`${t.feedbackAskLink} ${t.newTab}`}>{t.feedbackAskLink}</a>
      </p>

      <section aria-labelledby="shared-title" className="panel">
        <h3 id="shared-title">{t.shared}</h3>
        {result.shared.length === 0 ? <p className="hint">{t.noShared}</p> : (
          <ol className="shared">
            {result.shared.map((a) => (
              <li key={a.key}>
                <span>{a.name}</span>
                <span className="bars" aria-hidden="true">
                  <span className="bar mine" style={{ inlineSize: `${Math.min(100, Math.max(4, Math.round(a.mine * 400)))}%` }} />
                  <span className="bar theirs" style={{ inlineSize: `${Math.min(100, Math.max(4, Math.round(a.theirs * 400)))}%` }} />
                </span>
              </li>
            ))}
          </ol>
        )}
      </section>

      {result.candidates.length > 1 && (
        <section aria-labelledby="others-title" className="panel">
          <h3 id="others-title">{t.others}</h3>
          <ul className="candidates">
            {result.candidates.map((c) => (
              <li key={`${c.source}:${c.user}`}>
                <span>@{c.user}{c.similarity !== undefined ? ` · ${c.similarity.toFixed(2)}` : ''}</span>
                {c.source !== 'demo' && c.user !== result.twin.name && (
                  <button type="button" className="ghost small" disabled={loading} onClick={() => onPick(c)}>{t.pickOther(c.user)}</button>
                )}
              </li>
            ))}
          </ul>
        </section>
      )}
    </section>
  );
}
