# TwinScrobble + Audio Twin

**English** · [Português](README.pt-BR.md) · [Español](README.es.md)

Two projects in one repository:

1. **[`plugin/`](plugin/)** — *TwinScrobble*, a **Spotube 6.3+** plugin that scrobbles what you play to **ListenBrainz** (free, the main path) and, if you have an API key, to **Last.fm** at the same time.
2. **[`web/`](web/)** — *Audio Twin* (Gêmeo Musical), a web app that finds the person who listens to music like you do: compatibility, shared artists, the shared "off the beaten path" artist, a "gift song" and a shareable PNG card.

![Audio Twin result](docs/result.png)

## TwinScrobble plugin

### Install in Spotube 6.3

On Spotube 6.1 or 6.2, stay on [version 0.1.2](https://github.com/joaosnet/spotube-twinscrobble/releases/tag/v0.1.2): newer versions need Spotube 6.3.

1. In Spotube, open **Settings → Plugins** (Plugin Manager) and install it in one of three ways:
   - **From Spotube's list:** Spotube lists community plugins found on GitHub; look for **Spotube Twinscrobble**.
   - **From a link:** choose **Download from URL** and paste `https://github.com/joaosnet/spotube-twinscrobble/releases/latest/download/spotube-twinscrobble.smplug`.
   - **From a file:** download `spotube-twinscrobble.smplug` from the [latest release](https://github.com/joaosnet/spotube-twinscrobble/releases/latest) and choose **Install from file (.smplug)**.
2. Review the requested permissions (Network Requests, Persistent Storage and WebView, no cookie domains) and install.
3. Under **In use**, pick **TwinScrobble** for scrobbling (*Logs what you listen to*) and press **Login**. Later, the **gear** beside it opens the same page.

To update the plugin, install the new file and **quit and reopen Spotube**: until it restarts, it keeps running the previous version.

### Connect your accounts

![Plugin sign-in page](docs/login.png)

- **ListenBrainz** — create a free account at [listenbrainz.org](https://listenbrainz.org/), open [listenbrainz.org/settings](https://listenbrainz.org/settings/), copy your **User Token** and paste it into the plugin. The token is checked with `GET /1/validate-token`.
- **Last.fm (optional)** — user name and password. The password goes only to Last.fm (`auth.getMobileSession`) and is not stored; the plugin keeps only the session. Since 1 December 2026 Last.fm creates API keys only for **Last.fm Pro** subscribers, and the published builds of this plugin embed no key. With Pro, open *"Use my own Last.fm API account"* and paste the **API key** and **shared secret** from [last.fm/api/account/create](https://www.last.fm/api/account/create).
- Without Pro, use ListenBrainz alone. It can [import your Last.fm history](https://listenbrainz.org/settings/import/), and the official [Spotube Last.fm plugin](https://github.com/team-spotube/spotube-plugin-lastfm) uses the Spotube team's key. Spotube allows one scrobbling plugin at a time: pick this one for ListenBrainz or the official one for Last.fm.
- Either service works alone. Each one can be disconnected on its own from the same page; **Logout** in Spotube disconnects both.
- **After connecting**, the gear shows, for each service, how many plays are waiting and why the last attempt failed, with **Try now**. **Pause** stops recording on one service without disconnecting it; what you play while it is paused is not sent later. Disconnecting, or connecting another account, drops the plays still waiting.

### How it works

- Spotube calls the plugin when a play qualifies as a scrobble (half the track or 4 minutes). At that point the plugin sends **now playing** (`playing_now` / `track.updateNowPlaying`) and the **scrobble** (`single` with `listened_at` / `track.scrobble`).
- Services run in parallel and isolated: if one is down, takes longer than 20 s or asks to slow down (`HTTP 429` / `X-RateLimit-Reset-In`), the other carries on and the player never stalls.
- Undelivered plays wait in a per-service queue (up to 500 tracks) and are resent after the next successful request, when Spotube starts or with **Try now** — to ListenBrainz as `import`, to Last.fm in batches of 50 (Last.fm drops plays older than 14 days).
- Every request sends `User-Agent: SpotubeTwinScrobble/<version> (https://github.com/joaosnet/spotube-twinscrobble)`.
- The sign-in page talks to the plugin in two ways: the WebView bridge and periodic polling of the page itself, so sign-in works even when the bridge never becomes ready (the *"The app connection is not ready"* error).

**Known limits**

- Spotube's plugin API (0.3.0) only notifies the plugin when a play qualifies; there is no event when a track starts or is skipped. So *now playing* appears from that point and lasts only for the rest of the track; during the first half of the next track it is empty.
- Token and session live in Spotube's plugin storage, without extra encryption by the plugin. They are never written to logs.
- Spotube has no place where a plugin can add its own screen (the `metadata` ability would turn the plugin into a catalogue provider and replace your current one). So your twin shows in the **My twin** tab of the plugin's own page and in the web app. That tab loads the web app from `joaosnet.github.io` with your ListenBrainz user name after `#`, which is not sent to the server.

### Build

```bash
cd plugin
./gradlew :spotube_plugin_twinscrobble:check :spotube_plugin_twinscrobble:packageProductionPlugin
# → plugin/spotube_plugin_twinscrobble/build/distributions/plugin-production.smplug
```

Requires JDK 21+. If you have a Last.fm API key (Last.fm Pro), you can embed it in your own build with `plugin/local.properties` (`LASTFM_API_KEY`, `LASTFM_API_SECRET`).

## Audio Twin web app

Live at **https://joaosnet.github.io/spotube-twinscrobble/**.

- Enter your **ListenBrainz** user name (no password). **Last.fm** is optional and folded away, because reading Last.fm profiles needs an API key (Pro subscribers only). With both, statistics are merged without counting the same song twice.
- **Find my twin**: with ListenBrainz it uses `similar-users` and compares artist statistics; with Last.fm only, it ranks your friends (Last.fm has no public similar-users list).
- **Compare with someone**: compares two profiles and creates an **invite link** (`?with=lb:user` or `?with=lfm:user`).
- **Demo mode**: example data to try everything, even with a new account. While ListenBrainz has not computed a profile's statistics, the site counts its latest 1,000 plays instead. The list of similar users still comes from ListenBrainz and can take a few days for a new account.
- **PNG card** 1080×1350 to share, plus a link to your twin's profile.
- Portuguese and English, picked from the browser language.

| | |
|---|---|
| ![Form](docs/form.png) | ![PNG card](docs/card.png) |

**How the numbers are computed**

- *Compatibility*: cosine similarity between both artist lists, using log-scaled play counts (0–100%).
- *Core of your taste*: the shared artist with the highest share for both of you.
- *Off the beaten path*: the shared artist deepest in both lists.
- *Gift song*: your twin's most played track that you haven't heard (preferably by a shared artist); otherwise, a ListenBrainz recommendation.
- The published site has no Last.fm key. Last.fm Pro users can paste their own key, which stays in their browser. Without a key, everything works through ListenBrainz and Last.fm is skipped with a notice. Anyone hosting the site can embed a key with `VITE_LASTFM_API_KEY` at build time.

### Run locally

```bash
cd web
npm ci
npm run dev          # http://localhost:5173
npm test             # unit and integration tests (Vitest)
npm run test:e2e     # build + Playwright with mocked APIs
```

## Roadmap

### Find your twin inside Spotube

- **Done (0.1.2):** a **My twin** tab on the plugin's own page (opened by **Login** and, since 0.2.0, by the gear). It shows your twin, shared artists and the gift song without leaving the player.
- **Next: a "Plugins" area in Spotube.** Today's plugin API (0.3.0) has four abilities (`metadata`, `audio`, `lyrics`, `scrobble`), and none lets a plugin add a screen. We will propose to the Spotube team a new, non-exclusive `page` ability: a plugin declares a page (title, icon), and Spotube lists the pages of installed plugins in one place, for example a **Plugins** entry in the sidebar or a clickable plugin card (related: [team-spotube/spotube#3194](https://github.com/team-spotube/spotube/issues/3194)). Spotube opens the page in the WebView that plugins already use. TwinScrobble would use it for **Find my twin**, and other plugins for their own pages. The proposal has not been sent yet.

### Spotify, alongside ListenBrainz and Last.fm *(being designed)*

Goal: people who listen on Spotify can find their twin too, and anyone using both Spotify and Spotube gets one combined profile.

What shapes the design:

- Spotify has no scrobbling API, and plays in Spotube never reach your Spotify history, because Spotube streams the audio from other sources.
- Since February 2026, a Spotify app in Development Mode serves at most 5 users, and its owner needs Premium ([TechCrunch](https://techcrunch.com/2026/02/06/spotify-changes-developer-mode-api-to-require-premium-accounts-limits-test-users/), [Spotify](https://developer.spotify.com/blog/2026-07-23-web-api-quota-updates)). Extended Quota needs a registered business with 250,000 monthly users. A "Sign in with Spotify" button for everyone is therefore out of reach for this project.
- ListenBrainz already covers Spotify in two ways: it can link your Spotify account and record your Spotify plays, and it can import Spotify's *Extended streaming history* file ([add data](https://listenbrainz.org/add-data/)).

Plan, in order:

1. **Plugin:** a **Spotify** card on the sign-in page that explains and opens ListenBrainz's Spotify link and history import. Your plays in the Spotify app and in Spotube then land in the same ListenBrainz profile, which the twin search reads. The plugin never handles Spotify credentials.
2. **Site:** the same hint in the form ("Listen on Spotify? Link it to ListenBrainz").
3. **Site, "Use my Spotify file":** pick the JSON files of your Spotify data export. The browser reads them on your device and uploads nothing. The site builds your artist profile from them and then:
   - compares it with any ListenBrainz or Last.fm user;
   - finds twin candidates among the top listeners of your artists, using ListenBrainz's public [artist listeners](https://listenbrainz.readthedocs.io/en/latest/users/api/statistics.html) statistics (artist names are matched to MusicBrainz IDs first).
4. **Not planned:** our own Spotify sign-in, because of the limits above. We will revisit it if Spotify relaxes them.

Open questions: how well artist names from the Spotify file match MusicBrainz; duplicate plays when the same history comes from both the Spotify link and the file import; whether ListenBrainz's Spotify link keeps working under Spotify's 2026 rules.

Ideas for the roadmap are welcome through [feedback](#feedback).

## Feedback

Ideas, opinions and problems are welcome, in English, Portuguese or Spanish:

- [Send feedback or an idea](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=feedback.yml)
- [Report a problem](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=bug_report.yml)

Both open a short form on GitHub (a free account is needed). The site links to them in its footer and below each result. Never paste tokens, passwords or API keys in an issue.

## License

[AGPL-3.0-or-later](LICENSE).
