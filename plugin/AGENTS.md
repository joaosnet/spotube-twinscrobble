# TwinScrobble (ListenBrainz + Last.fm) Spotube Plugin

## Project

Kotlin Multiplatform Spotube plugin generated from the Spotube plugin template (plugin API 0.3.0, Spotube 6.3+). Scrobbles to ListenBrainz and Last.fm through `DualScrobbler`; sign-in and the gear (`CoreAPI.configure`) run on `src/loginPage/login.html`; read `../DESIGN.md` before changing how that page looks or speaks. QuickJS (Zipline) rejects `return` inside `try/finally` in suspend lambdas; `PluginRuntimeTest` loads the compiled plugin to catch that.

## Build and test

```bash
./gradlew :spotube_plugin_twinscrobble:jsBrowserTest
./gradlew :spotube_plugin_twinscrobble:jsBrowserDistribution
./gradlew :spotube_plugin_twinscrobble:jvmTest
./gradlew :spotube_plugin_twinscrobble:check
```

## Structure

- `commonMain`: shared provider and Spotube API implementations
- `jsMain`: Zipline plugin entry point
- `jvmTest`: JVM integration tests
- `spotubePlugin {}` in the module Gradle build: Spotube plugin metadata. Keep `cookieDomains` in sync with every host passed to `webViewAPI.getCookies` or scripted with `webViewAPI.evaluateJavaScript`; the host app refuses undeclared hosts. If generated with `--newpipe`, `service.newPipeAPI` is the host-provided fallback extractor.

Package namespace: `io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble`
