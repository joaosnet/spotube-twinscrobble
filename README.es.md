# TwinScrobble + Gemelo Musical

[English](README.md) · [Português](README.pt-BR.md) · **Español**

Dos proyectos en un repositorio:

1. **[`plugin/`](plugin/)** — *TwinScrobble*, un plugin para **Spotube 6.1+** que envía lo que escuchas a **ListenBrainz** (gratis, el camino principal) y, si tienes una clave de API, también a **Last.fm**, al mismo tiempo.
2. **[`web/`](web/)** — *Gêmeo Musical* (Gemelo Musical), un sitio que encuentra a la persona que escucha música como tú: compatibilidad, artistas en común, el artista "fuera de lo común", una "canción de regalo" y una tarjeta PNG para compartir.

![Resultado de Gêmeo Musical](docs/result.png)

## Plugin TwinScrobble

### Instalar en Spotube 6.1

1. En Spotube, abre **Ajustes → Plugins** (Gestor de plugins) e instálalo de una de estas formas:
   - **Desde la lista de Spotube:** Spotube muestra los plugins de la comunidad publicados en GitHub; busca **Spotube Twinscrobble**.
   - **Desde un enlace:** elige **Descargar desde URL** y pega `https://github.com/joaosnet/spotube-twinscrobble/releases/latest/download/spotube-twinscrobble.smplug`.
   - **Desde un archivo:** descarga `spotube-twinscrobble.smplug` desde la [página de versiones](https://github.com/joaosnet/spotube-twinscrobble/releases/latest) y elige **Instalar desde archivo (.smplug)**.
2. Revisa los permisos solicitados (Network Requests, Persistent Storage y WebView, sin dominios de cookies) e instala.
3. En la sección **In use**, elige **TwinScrobble** para el scrobbling (*Logs what you listen to*) y pulsa **Iniciar sesión**.

Para actualizar el plugin, instala el archivo nuevo y **cierra y vuelve a abrir Spotube**: hasta que se reinicie, sigue ejecutando la versión anterior.

### Conectar tus cuentas

![Pantalla de inicio de sesión del plugin](docs/login.png)

- **ListenBrainz** — crea una cuenta gratis en [listenbrainz.org](https://listenbrainz.org/), abre [listenbrainz.org/settings](https://listenbrainz.org/settings/), copia tu **User Token** y pégalo en el plugin. El token se comprueba con `GET /1/validate-token`.
- **Last.fm (opcional)** — usuario y contraseña. La contraseña va solo a Last.fm (`auth.getMobileSession`) y no se guarda; el plugin conserva solo la sesión. Desde el 1 de diciembre de 2026, Last.fm solo crea claves de API para suscriptores de **Last.fm Pro**, y las versiones publicadas de este plugin no incluyen ninguna clave. Si tienes Pro, abre *"Use my own Last.fm API account"* y pega la **API key** y el **shared secret** creados en [last.fm/api/account/create](https://www.last.fm/api/account/create).
- Sin Pro, usa solo ListenBrainz. Puede [importar tu historial de Last.fm](https://listenbrainz.org/settings/import/), y el plugin oficial [Last.fm de Spotube](https://github.com/team-spotube/spotube-plugin-lastfm) usa la clave del equipo de Spotube. Spotube admite un solo plugin de scrobbling a la vez: elige este para ListenBrainz o el oficial para Last.fm.
- Cada servicio funciona solo y se puede desconectar por separado desde la misma pantalla; **Cerrar sesión** en Spotube desconecta ambos.

La pantalla de inicio de sesión del plugin está en inglés y en portugués, según el idioma del sistema.

### Cómo funciona

- Spotube llama al plugin cuando la pista cuenta como scrobble (la mitad de la canción o 4 minutos). En ese momento el plugin envía **reproduciendo ahora** (`playing_now` / `track.updateNowPlaying`) y el **scrobble** (`single` con `listened_at` / `track.scrobble`).
- Los servicios funcionan en paralelo y aislados: si uno falla, tarda más de 20 s o pide una pausa (`HTTP 429` / `X-RateLimit-Reset-In`), el otro sigue y el reproductor nunca se bloquea.
- Lo que no se entregó queda en una cola por servicio (hasta 500 pistas) y se reenvía tras el siguiente envío correcto: a ListenBrainz como `import` y a Last.fm en lotes de 50 (Last.fm ignora pistas de más de 14 días).
- Todas las peticiones envían `User-Agent: SpotubeTwinScrobble/<versión> (https://github.com/joaosnet/spotube-twinscrobble)`.
- La pantalla de inicio de sesión habla con el plugin de dos formas: el puente del WebView y una lectura periódica de la propia página. Así el inicio de sesión funciona aunque el puente nunca esté listo (el error *"The app connection is not ready"*).

**Límites conocidos**

- La API de plugins de Spotube (0.2.0) solo avisa al plugin cuando la pista ya cuenta como scrobble; no hay aviso al empezar una canción ni al saltarla. Por eso "reproduciendo ahora" aparece desde ese punto y dura solo lo que queda de la pista; durante la primera mitad de la siguiente canción queda vacío.
- El token y la sesión se guardan en el almacenamiento de plugins de Spotube, sin cifrado propio del plugin. Nunca se escriben en los registros.
- No hay una sección "Música de tu gemelo" dentro de Spotube: requeriría la capacidad `metadata`, que convertiría el plugin en un proveedor de catálogo y sustituiría al actual. La parte visual está en el sitio.

### Compilar

```bash
cd plugin
./gradlew :spotube_plugin_twinscrobble:check :spotube_plugin_twinscrobble:packageProductionPlugin
# → plugin/spotube_plugin_twinscrobble/build/distributions/plugin-production.smplug
```

Requiere JDK 21+. Si tienes una clave de API de Last.fm (Last.fm Pro), puedes incluirla en tu propia compilación con `plugin/local.properties` (`LASTFM_API_KEY`, `LASTFM_API_SECRET`).

## Sitio Gêmeo Musical

Disponible en **https://joaosnet.github.io/spotube-twinscrobble/**. El sitio está en portugués e inglés (se elige según el idioma del navegador).

- Escribe tu usuario de **ListenBrainz** (sin contraseña). **Last.fm** es opcional y está en un bloque plegado, porque leer perfiles de Last.fm requiere una clave de API (solo para suscriptores Pro). Con ambos, las estadísticas se combinan sin contar dos veces la misma canción.
- **Encontrar a mi gemelo**: con ListenBrainz usa `similar-users` y compara las estadísticas de artistas; solo con Last.fm, compara con tus amigos (Last.fm no tiene una lista pública de usuarios similares).
- **Comparar con alguien**: compara dos perfiles y crea un **enlace de invitación** (`?with=lb:usuario` o `?with=lfm:usuario`).
- **Modo demo**: datos de ejemplo para probarlo todo, incluso con una cuenta nueva. Las cuentas nuevas de ListenBrainz tardan unos días en tener estadísticas.
- **Tarjeta PNG** de 1080×1350 para compartir y enlace al perfil del gemelo.

| | |
|---|---|
| ![Formulario](docs/form.png) | ![Tarjeta PNG](docs/card.png) |

**Cómo se calculan los números**

- *Compatibilidad*: similitud del coseno entre las listas de artistas de ambos, con reproducciones en escala logarítmica (0–100 %).
- *Núcleo del gusto*: el artista en común con mayor peso para los dos.
- *Fuera de lo común*: el artista en común más profundo en ambas listas.
- *Canción de regalo*: la pista más escuchada por tu gemelo que tú aún no has oído (de preferencia de un artista en común); si no la hay, una recomendación de ListenBrainz.
- El sitio publicado no incluye clave de Last.fm. Quien tenga Last.fm Pro puede pegar su propia clave, que se queda solo en su navegador. Sin clave, todo funciona con ListenBrainz y Last.fm se omite con un aviso. Quien aloje el sitio puede incluir una clave con `VITE_LASTFM_API_KEY` al compilar.

### Ejecutar localmente

```bash
cd web
npm ci
npm run dev          # http://localhost:5173
npm test             # pruebas unitarias y de integración (Vitest)
npm run test:e2e     # build + Playwright con APIs simuladas
```

## Próximos pasos

- **Encontrar a tu gemelo dentro de Spotube.** Una pestaña "Mi gemelo" en el propio Spotube, con tu gemelo musical, los artistas en común y la canción de regalo, sin salir del reproductor. Hay dos caminos:
  - *Corto plazo:* una pestaña "Mi gemelo" en la propia pantalla del plugin (la que se abre con **Iniciar sesión**), que ya funciona en el WebView de Spotube y puede leer ListenBrainz directamente.
  - *Integración completa:* una pantalla real en Spotube. La API de plugins actual (0.2.0) no permite que un plugin añada pantallas; la única opción, la capacidad `metadata`, sustituiría tu proveedor de catálogo. Esto necesita un nuevo punto de extensión en Spotube, que pensamos proponer al equipo de Spotube.

Las ideas para los próximos pasos son bienvenidas en [comentarios](#comentarios).

## Comentarios

Las ideas, opiniones y problemas son bienvenidos, en español, inglés o portugués:

- [Enviar comentarios o una idea](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=feedback.yml)
- [Informar de un problema](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=bug_report.yml)

Ambos abren un formulario breve en GitHub (se necesita una cuenta gratuita). El sitio tiene estos enlaces en el pie de página y debajo de cada resultado. Nunca pegues tokens, contraseñas ni claves de API en una issue.

## Licencia

[AGPL-3.0-or-later](LICENSE).
