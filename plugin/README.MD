# TwinScrobble plugin (Spotube 6.1+)

Kotlin Multiplatform / Zipline plugin that scrobbles Spotube plays to ListenBrainz and/or Last.fm.
See the [main README](../README.md) for installation and usage.

## Build and test

```bash
./gradlew :spotube_plugin_twinscrobble:jvmTest                 # unit + QuickJS runtime tests
./gradlew :spotube_plugin_twinscrobble:check
./gradlew :spotube_plugin_twinscrobble:packageProductionPlugin # build/distributions/plugin-production.smplug
```

Optional Last.fm API account embedded at build time: put `LASTFM_API_KEY` and `LASTFM_API_SECRET`
in `local.properties` (git-ignored) or in the environment. Without them, users enter their own API
account on the plugin's sign-in page.

## Layout

- `src/commonMain` – providers (`ListenBrainz.kt`, `Lastfm.kt`), `DualScrobbler`, sign-in (`LoginController`, `RealCoreAPI`)
- `src/loginPage/login.html` – the sign-in page shown in Spotube's WebView (turned into a Kotlin constant at build time). Its look and wording follow [DESIGN.md](../DESIGN.md)
- `src/jsMain/js.kt` – Zipline entry point
- `src/jvmTest` – unit tests and `PluginRuntimeTest`, which loads the compiled plugin into QuickJS like Spotube does
