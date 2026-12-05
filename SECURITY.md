# Security policy

**English** · Português e español abaixo / abajo.

## Supported versions

Only the latest release of the TwinScrobble plugin and the current version of the Audio Twin site (https://joaosnet.github.io/spotube-twinscrobble/) receive security fixes.

| Component | Supported |
| --- | --- |
| TwinScrobble plugin, latest release | ✓ |
| Older plugin releases | — |
| Audio Twin site (`main`) | ✓ |

## Reporting a vulnerability

**Please do not open a public issue for security problems.** Report them privately:

1. Go to the [Security tab](https://github.com/joaosnet/spotube-twinscrobble/security) and choose **Report a vulnerability** ([direct link](https://github.com/joaosnet/spotube-twinscrobble/security/advisories/new)).
2. Describe the problem, the affected component and version, and the steps to reproduce it.
3. **Never include real tokens, passwords, session keys or API keys** — yours or anyone else's. Use placeholders.

This is a hobby project maintained by one person. I aim to acknowledge a report within **7 days** and to share a plan or fix within **30 days**. I will credit you in the advisory unless you prefer otherwise, and I ask that you wait for the fix before disclosing details publicly.

## Scope

In scope:

- The plugin's handling of the ListenBrainz token, the Last.fm session, password and API secret (storage, logs, network use).
- The plugin's sign-in page (HTML/JavaScript running in Spotube's WebView).
- The Audio Twin site: cross-site scripting, unsafe handling of user names or invite links, data leaving the browser unexpectedly.
- The GitHub Actions workflows and release process (for example, a way to tamper with the published `.smplug`).

Out of scope:

- Problems in Spotube itself — report them to [team-spotube/spotube](https://github.com/team-spotube/spotube/security).
- Problems in ListenBrainz or Last.fm services — report them to MetaBrainz or Last.fm.
- Rate limiting by those services, or attacks that need full control of the user's device.

## How credentials are handled

- The ListenBrainz token and Last.fm session live only in Spotube's plugin storage; the Last.fm password is sent only to Last.fm to create a session and is never stored. None of them are logged.
- The plugin talks only to `api.listenbrainz.org` and `ws.audioscrobbler.com`, plus `api.github.com` to check for a newer release of itself (no credentials are sent there).
- The site needs no password and has no server: it calls the public ListenBrainz and Last.fm APIs from the visitor's browser under a strict Content Security Policy. An optional Last.fm API key pasted by a visitor stays in that browser's local storage.

---

## Português

Não abra issue pública para falhas de segurança. Use **Report a vulnerability** na [aba Security](https://github.com/joaosnet/spotube-twinscrobble/security/advisories/new) e descreva o problema, a versão e como reproduzir. **Nunca inclua tokens, senhas ou chaves reais.** Respondo em até 7 dias e busco uma correção em até 30 dias. Só a versão mais recente do plugin e o site atual recebem correções. Problemas do próprio Spotube, do ListenBrainz ou do Last.fm devem ir para esses projetos.

## Español

No abras una issue pública para fallos de seguridad. Usa **Report a vulnerability** en la [pestaña Security](https://github.com/joaosnet/spotube-twinscrobble/security/advisories/new) y describe el problema, la versión y cómo reproducirlo. **Nunca incluyas tokens, contraseñas ni claves reales.** Respondo en un máximo de 7 días y busco una corrección en un máximo de 30 días. Solo la última versión del plugin y el sitio actual reciben correcciones. Los problemas del propio Spotube, de ListenBrainz o de Last.fm deben ir a esos proyectos.
