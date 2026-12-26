# TwinScrobble + Gemelo Musical

[English](README.md) · [Português](README.pt-BR.md) · **Español**

Dos proyectos en un repositorio:

1. **[`plugin/`](plugin/)** — *TwinScrobble*, un plugin para **Spotube 6.3+** que envía lo que escuchas a **ListenBrainz** (gratis, el camino principal) y, si tienes una clave de API, también a **Last.fm**, al mismo tiempo.
2. **[`web/`](web/)** — *Gêmeo Musical* (Gemelo Musical), un sitio que encuentra a la persona que escucha música como tú: compatibilidad, artistas en común, el artista "fuera de lo común", una "canción de regalo" y una tarjeta PNG para compartir.

![Resultado de Gêmeo Musical](docs/result.png)

## Plugin TwinScrobble

### Instalar en Spotube 6.3

En Spotube 6.1 o 6.2, quédate en la [versión 0.1.2](https://github.com/joaosnet/spotube-twinscrobble/releases/tag/v0.1.2): las más nuevas necesitan Spotube 6.3.

1. En Spotube, abre **Ajustes → Plugins** (Gestor de plugins) e instálalo de una de estas formas:
   - **Desde la lista de Spotube:** Spotube muestra los plugins de la comunidad publicados en GitHub; busca **Spotube Twinscrobble**.
   - **Desde un enlace:** elige **Descargar desde URL** y pega `https://github.com/joaosnet/spotube-twinscrobble/releases/latest/download/spotube-twinscrobble.smplug`.
   - **Desde un archivo:** descarga `spotube-twinscrobble.smplug` desde la [página de versiones](https://github.com/joaosnet/spotube-twinscrobble/releases/latest) y elige **Instalar desde archivo (.smplug)**.
2. Revisa los permisos solicitados (Network Requests, Persistent Storage y WebView, sin dominios de cookies) e instala.
3. En la sección **In use**, elige **TwinScrobble** para el scrobbling (*Logs what you listen to*) y pulsa **Iniciar sesión**. Después, el **engranaje** de al lado abre la misma pantalla.

Para actualizar el plugin, instala el archivo nuevo y **cierra y vuelve a abrir Spotube**: hasta que se reinicie, sigue ejecutando la versión anterior.

### Conectar tus cuentas

![Pantalla de inicio de sesión del plugin](docs/login.png)

- **ListenBrainz** — crea una cuenta gratis en [listenbrainz.org](https://listenbrainz.org/), abre [listenbrainz.org/settings](https://listenbrainz.org/settings/), copia tu **User Token** y pégalo en el plugin. El token se comprueba con `GET /1/validate-token`.
- **Last.fm (opcional)** — usuario y contraseña. La contraseña va solo a Last.fm (`auth.getMobileSession`) y no se guarda; el plugin conserva solo la sesión. Desde el 1 de diciembre de 2026, Last.fm solo crea claves de API para suscriptores de **Last.fm Pro**, y las versiones publicadas de este plugin no incluyen ninguna clave. Si tienes Pro, abre *"Use my own Last.fm API account"* y pega la **API key** y el **shared secret** creados en [last.fm/api/account/create](https://www.last.fm/api/account/create).
- Sin Pro, usa solo ListenBrainz. Puede [importar tu historial de Last.fm](https://listenbrainz.org/settings/import/), y el plugin oficial [Last.fm de Spotube](https://github.com/team-spotube/spotube-plugin-lastfm) usa la clave del equipo de Spotube. Spotube admite un solo plugin de scrobbling a la vez: elige este para ListenBrainz o el oficial para Last.fm.
- Cada servicio funciona solo y se puede desconectar por separado desde la misma pantalla; **Cerrar sesión** en Spotube desconecta ambos.

La pantalla de inicio de sesión del plugin está en inglés y en portugués, según el idioma del sistema.
- **Después de conectar**, el engranaje muestra, en cada servicio, cuántas canciones esperan el envío y por qué falló el último intento, con **Intentar ahora**. **Pausar** deja de registrar en un servicio sin desconectarlo; lo que escuches durante la pausa no se envía después. Desconectar, o conectar otra cuenta, descarta las canciones que aún esperan.

### Cómo funciona

- Spotube llama al plugin cuando la pista cuenta como scrobble (la mitad de la canción o 4 minutos). En ese momento el plugin envía **reproduciendo ahora** (`playing_now` / `track.updateNowPlaying`) y el **scrobble** (`single` con `listened_at` / `track.scrobble`).
- Los servicios funcionan en paralelo y aislados: si uno falla, tarda más de 20 s o pide una pausa (`HTTP 429` / `X-RateLimit-Reset-In`), el otro sigue y el reproductor nunca se bloquea.
- Lo que no se entregó queda en una cola por servicio (hasta 500 pistas) y se reenvía tras el siguiente envío correcto, al abrir Spotube o con **Intentar ahora**: a ListenBrainz como `import` y a Last.fm en lotes de 50 (Last.fm ignora pistas de más de 14 días).
- Todas las peticiones envían `User-Agent: SpotubeTwinScrobble/<versión> (https://github.com/joaosnet/spotube-twinscrobble)`.
- La pantalla de inicio de sesión habla con el plugin de dos formas: el puente del WebView y una lectura periódica de la propia página. Así el inicio de sesión funciona aunque el puente nunca esté listo (el error *"The app connection is not ready"*).

**Límites conocidos**

- La API de plugins de Spotube (0.3.0) solo avisa al plugin cuando la pista ya cuenta como scrobble; no hay aviso al empezar una canción ni al saltarla. Por eso "reproduciendo ahora" aparece desde ese punto y dura solo lo que queda de la pista; durante la primera mitad de la siguiente canción queda vacío.
- El token y la sesión se guardan en el almacenamiento de plugins de Spotube, sin cifrado propio del plugin. Nunca se escriben en los registros.
- Spotube no tiene un lugar donde un plugin pueda añadir su propia pantalla (la habilidad `metadata` convertiría el plugin en un proveedor de catálogo y sustituiría al actual). Por eso tu gemelo aparece en la pestaña **Mi gemelo** de la pantalla del propio plugin y en el sitio. Esa pestaña carga el sitio de `joaosnet.github.io` con tu usuario de ListenBrainz después del `#`, parte de la dirección que no se envía al servidor.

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
- **Modo demo**: datos de ejemplo para probarlo todo, incluso con una cuenta nueva. Mientras ListenBrainz no calcula las estadísticas de un perfil, el sitio cuenta sus últimas 1000 canciones. La lista de personas parecidas sigue viniendo de ListenBrainz y puede tardar unos días en una cuenta nueva.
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

### Encontrar a tu gemelo dentro de Spotube

- **Hecho (0.1.2):** una pestaña **Mi gemelo** en la propia pantalla del plugin (la que se abre con **Iniciar sesión** y, desde la 0.2.0, con el engranaje), con tu gemelo, los artistas en común y la canción de regalo, sin salir del reproductor.
- **Siguiente: un área "Plugins" en Spotube.** La API de plugins actual (0.3.0) tiene cuatro habilidades (`metadata`, `audio`, `lyrics`, `scrobble`), y ninguna permite que un plugin añada una pantalla. Propondremos al equipo de Spotube una nueva habilidad `page`, que no excluye a las demás: el plugin declara una página (título e icono), y Spotube reúne las páginas de los plugins instalados en un solo lugar, por ejemplo una entrada **Plugins** en la barra lateral o la tarjeta del plugin clicable (relacionado: [team-spotube/spotube#3194](https://github.com/team-spotube/spotube/issues/3194)). Spotube abre la página en el WebView que los plugins ya usan. TwinScrobble la usaría para **Encontrar a mi gemelo**, y otros plugins para sus propias pantallas. La propuesta aún no se ha enviado.

### Spotify, junto con ListenBrainz y Last.fm *(en diseño)*

Objetivo: quien escucha en Spotify también encuentra a su gemelo, y quien usa Spotify y Spotube tiene un solo perfil que suma los dos.

Lo que define el diseño:

- Spotify no tiene API de scrobbling, y lo que reproduces en Spotube nunca llega a tu historial de Spotify, porque Spotube obtiene el audio de otras fuentes.
- Desde febrero de 2026, una app de Spotify en modo de desarrollo atiende como máximo a 5 usuarios, y su dueño necesita Premium ([TechCrunch](https://techcrunch.com/2026/02/06/spotify-changes-developer-mode-api-to-require-premium-accounts-limits-test-users/), [Spotify](https://developer.spotify.com/blog/2026-07-23-web-api-quota-updates)). La cuota extendida exige una empresa registrada con 250 000 usuarios al mes. Un botón "Iniciar sesión con Spotify" para todos queda fuera del alcance de este proyecto.
- ListenBrainz ya cubre Spotify de dos maneras: vincula tu cuenta de Spotify y registra lo que escuchas allí, e importa el archivo *Historial de streaming ampliado* de Spotify ([añadir datos](https://listenbrainz.org/add-data/)).

Plan, en este orden:

1. **Plugin:** una tarjeta **Spotify** en la pantalla de inicio de sesión, que explica y abre la vinculación con Spotify y la importación del historial en ListenBrainz. Así, lo que escuchas en la app de Spotify y en Spotube llega al mismo perfil de ListenBrainz, que la búsqueda del gemelo lee. El plugin nunca maneja credenciales de Spotify.
2. **Sitio:** la misma sugerencia en el formulario ("¿Escuchas en Spotify? Vincúlalo a ListenBrainz").
3. **Sitio, "Usar mi archivo de Spotify":** eliges los archivos JSON de la exportación de datos de Spotify. El navegador los lee en tu dispositivo y no envía nada. El sitio arma tu perfil de artistas y luego:
   - lo compara con cualquier usuario de ListenBrainz o Last.fm;
   - busca candidatos a gemelo entre los principales oyentes de tus artistas, con las estadísticas públicas de [oyentes por artista](https://listenbrainz.readthedocs.io/en/latest/users/api/statistics.html) de ListenBrainz (antes, los nombres de los artistas se vinculan a los IDs de MusicBrainz).
4. **Fuera del plan:** un inicio de sesión propio con Spotify, por los límites anteriores. Lo revisaremos si Spotify los relaja.

Preguntas abiertas: si los nombres de artistas del archivo de Spotify coinciden bien con MusicBrainz; escuchas duplicadas cuando el mismo historial llega por la vinculación con Spotify y por la importación del archivo; si la vinculación de ListenBrainz con Spotify sigue funcionando con las reglas de 2026.

Las ideas para los próximos pasos son bienvenidas en [comentarios](#comentarios).

## Comentarios

Las ideas, opiniones y problemas son bienvenidos, en español, inglés o portugués:

- [Enviar comentarios o una idea](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=feedback.yml)
- [Informar de un problema](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=bug_report.yml)

Ambos abren un formulario breve en GitHub (se necesita una cuenta gratuita). El sitio tiene estos enlaces en el pie de página y debajo de cada resultado. Nunca pegues tokens, contraseñas ni claves de API en una issue.

## Licencia

[AGPL-3.0-or-later](LICENSE).
