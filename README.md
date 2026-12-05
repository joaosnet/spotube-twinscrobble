# TwinScrobble + Gêmeo Musical

**PT-BR** · [English](#english)

Dois projetos num repositório:

1. **[`plugin/`](plugin/)** — *TwinScrobble*, plugin para o **Spotube 6.1+** que envia o que você ouve para o **ListenBrainz** (grátis, o caminho principal) e, se você tiver chave de API, também para o **Last.fm**, ao mesmo tempo.
2. **[`web/`](web/)** — *Gêmeo Musical*, site que acha a pessoa que ouve música como você, com compatibilidade, artistas em comum, o artista "fora da curva", uma "música de presente" e um card PNG para compartilhar.

![Resultado do Gêmeo Musical](docs/result.png)

## Plugin TwinScrobble

### Instalar no Spotube 6.1

1. Baixe `spotube-twinscrobble.smplug` na [página de releases](https://github.com/joaosnet/spotube-twinscrobble/releases/latest).
2. No Spotube, abra **Configurações → Plugins** (Gerenciador de plugins) e use **Instalar de arquivo (.smplug)**.
3. Confira as permissões pedidas (Network Requests, Persistent Storage e WebView, sem domínios de cookies) e instale.
4. Na seção **In use**, escolha **TwinScrobble** para o scrobbling (*Logs what you listen to*) e clique em **Entrar**.

### Conectar as contas

![Tela de login do plugin](docs/login.png)

- **ListenBrainz** — crie uma conta grátis em [listenbrainz.org](https://listenbrainz.org/), abra [listenbrainz.org/settings](https://listenbrainz.org/settings/), copie o **User Token** e cole no plugin. O token é conferido em `GET /1/validate-token`.
- **Last.fm (opcional)** — usuário e senha. A senha vai só para o Last.fm (`auth.getMobileSession`) e não fica salva; o plugin guarda só a sessão. Desde 1º de dezembro de 2026 o Last.fm só cria chave de API para assinantes do **Last.fm Pro**, e as versões publicadas deste plugin não trazem chave embutida. Se você tem o Pro, abra *"Usar minha própria conta de API do Last.fm"* e cole a **API key** e o **shared secret** criados em [last.fm/api/account/create](https://www.last.fm/api/account/create).
- Sem o Pro, use só o ListenBrainz. Ele [importa seu histórico do Last.fm](https://listenbrainz.org/settings/import/), e o plugin oficial [Last.fm do Spotube](https://github.com/team-spotube/spotube-plugin-lastfm) usa a chave da equipe do Spotube. O Spotube aceita só um plugin de scrobbling por vez: escolha este para o ListenBrainz ou o oficial para o Last.fm.
- Pode usar só um dos dois. Cada serviço pode ser desconectado sozinho na mesma tela; **Sair** no Spotube desconecta os dois.

### Como funciona

- O Spotube chama o plugin quando a faixa conta como scrobble (metade da música ou 4 minutos). Nesse momento o plugin envia **tocando agora** (`playing_now` / `track.updateNowPlaying`) e o **scrobble** (`single` com `listened_at` / `track.scrobble`).
- Os serviços rodam em paralelo e isolados: se um cair, demorar mais de 20 s ou pedir pausa (`HTTP 429` / `X-RateLimit-Reset-In`), o outro continua e o player nunca trava.
- O que não foi entregue fica numa fila por serviço (até 500 faixas) e é reenviado no próximo envio bem-sucedido — no ListenBrainz como `import`, no Last.fm em lotes de 50 (o Last.fm ignora faixas com mais de 14 dias).
- Todas as chamadas mandam `User-Agent: SpotubeTwinScrobble/<versão> (https://github.com/joaosnet/spotube-twinscrobble)`.
- A tela de login fala com o plugin por dois caminhos: a ponte do WebView e uma leitura periódica da própria página. Assim o login funciona mesmo quando a ponte não fica pronta (o erro *"The app connection is not ready"*).

**Limites conhecidos**

- A API de plugins do Spotube (0.2.0) só avisa o plugin quando a faixa já conta como scrobble; não há aviso no início da música. Por isso o "tocando agora" aparece a partir desse ponto e dura só o tempo que falta da faixa; na primeira metade da música seguinte, ele fica vazio.
- Token e sessão ficam no armazenamento de plugins do Spotube, sem criptografia própria do plugin. Nunca são escritos em logs.
- Não há seção "Música do seu Gêmeo" dentro do Spotube: isso exigiria a capacidade `metadata`, que transformaria o plugin num provedor de catálogo e substituiria o atual. Toda a parte visual fica no site.

### Compilar

```bash
cd plugin
./gradlew :spotube_plugin_twinscrobble:check :spotube_plugin_twinscrobble:packageProductionPlugin
# → plugin/spotube_plugin_twinscrobble/build/distributions/plugin-production.smplug
```

Requer JDK 21+. Quem tem uma chave de API do Last.fm (Last.fm Pro) pode embuti-la no próprio build com `plugin/local.properties` (`LASTFM_API_KEY`, `LASTFM_API_SECRET`).

## Site Gêmeo Musical

No ar em **https://joaosnet.github.io/spotube-twinscrobble/**.

- Informe seu usuário do **ListenBrainz** (sem senha). O **Last.fm** é opcional e fica num bloco recolhido, porque ler perfis do Last.fm exige chave de API (só para assinantes Pro). Com os dois, as estatísticas são unidas sem contar a mesma música duas vezes.
- **Encontrar meu gêmeo**: pelo ListenBrainz usa `similar-users` e compara as estatísticas de artistas; só com Last.fm compara você com seus amigos (o Last.fm não tem lista pública de semelhantes).
- **Comparar com alguém**: compara dois perfis e gera um **link de convite** (`?with=lb:usuario` ou `?with=lfm:usuario`).
- **Modo demo**: dados de exemplo para testar tudo mesmo com conta nova.
- **Card PNG** 1080×1350 para compartilhar, e link para o perfil do gêmeo.
- Português e inglês.

| | |
|---|---|
| ![Formulário](docs/form.png) | ![Card PNG](docs/card.png) |

**Como os números são calculados**

- *Compatibilidade*: similaridade de cosseno entre as listas de artistas dos dois, com contagens em escala logarítmica (0–100%).
- *Núcleo do gosto*: o artista em comum com maior participação para os dois.
- *Fora da curva*: o artista em comum mais fundo nas duas listas.
- *Música de presente*: a faixa mais ouvida pelo gêmeo que você ainda não ouviu (de preferência de um artista em comum); sem isso, uma recomendação do ListenBrainz.
- O site publicado não traz chave do Last.fm. Quem tem o Last.fm Pro pode colar a própria chave, que fica só no navegador. Sem chave, tudo funciona pelo ListenBrainz e o Last.fm é ignorado com um aviso. Quem hospedar o site pode embutir uma chave com `VITE_LASTFM_API_KEY` no build.

### Rodar localmente

```bash
cd web
npm ci
npm run dev          # http://localhost:5173
npm test             # testes unitários e de integração (Vitest)
npm run test:e2e     # build + Playwright com APIs simuladas
```

## Licença

[AGPL-3.0-or-later](LICENSE).

---

<a id="english"></a>

# English

Two projects in one repository:

1. **[`plugin/`](plugin/)** — *TwinScrobble*, a **Spotube 6.1+** plugin that scrobbles your plays to **ListenBrainz** (free, the main path) and, if you have an API key, to **Last.fm** at the same time.
2. **[`web/`](web/)** — *Audio Twin* (Gêmeo Musical), a web app that finds your musical twin: compatibility, shared artists, the shared "off the beaten path" artist, a "gift song" and a shareable PNG card.

## TwinScrobble plugin

**Install:** download `spotube-twinscrobble.smplug` from the [latest release](https://github.com/joaosnet/spotube-twinscrobble/releases/latest), then in Spotube open **Settings → Plugins** (Plugin Manager) → **Install from file (.smplug)**, review the permissions, pick **TwinScrobble** for scrobbling under **In use** (*Logs what you listen to*) and press **Login**.

**Accounts**

- **ListenBrainz** — paste the **User Token** from [listenbrainz.org/settings](https://listenbrainz.org/settings/) (checked with `GET /1/validate-token`).
- **Last.fm (optional)** — user name and password. The password goes only to Last.fm (`auth.getMobileSession`) and is not stored. Since 1 December 2026 Last.fm creates API keys only for **Last.fm Pro** subscribers, and the published builds of this plugin embed no key. With Pro, open *"Use my own Last.fm API account"* and paste the API key and shared secret from [last.fm/api/account/create](https://www.last.fm/api/account/create).
- Without Pro, use ListenBrainz alone: it can [import your Last.fm history](https://listenbrainz.org/settings/import/). The official [Spotube Last.fm plugin](https://github.com/team-spotube/spotube-plugin-lastfm) uses the Spotube team's key; Spotube allows one scrobbling plugin at a time, so pick this one for ListenBrainz or the official one for Last.fm.
- Either service works alone and can be disconnected on its own.

**Behaviour**

- When Spotube reports a qualifying play (half the track or 4 minutes), the plugin sends *now playing* and the *scrobble* to every connected service.
- Services run in parallel and isolated: a failure, a 20 s timeout or a rate limit (`HTTP 429`, `X-RateLimit-Reset-In`) on one never affects the other or the player.
- Undelivered plays are queued per service (up to 500) and retried after the next successful request.
- The sign-in page talks to the plugin through the WebView bridge *and* through page polling, so it works even when the bridge never becomes ready ("The app connection is not ready").

**Known limits:** plugin API 0.2.0 only notifies the plugin when a play qualifies, so *now playing* starts at that point and lasts only for the rest of the track (it is empty during the first half of the next one); credentials live in Spotube's plugin storage without extra encryption (never logged); a "your twin's music" section inside Spotube would need the `metadata` capability, which would replace your catalogue provider, so the twin experience lives in the web app.

**Build:** `cd plugin && ./gradlew :spotube_plugin_twinscrobble:check :spotube_plugin_twinscrobble:packageProductionPlugin` (JDK 21+).

## Audio Twin web app

Live at **https://joaosnet.github.io/spotube-twinscrobble/**. Enter your ListenBrainz user name (no password). Last.fm is optional and folded away, because reading Last.fm profiles needs an API key (Pro subscribers only). ListenBrainz twins come from `similar-users`; with Last.fm only, your friends are ranked by compatibility. Compare with anyone and share an invite link, try **Demo mode** with example data, and download a 1080×1350 PNG card. Portuguese and English.

Compatibility is the cosine similarity of both artist lists using log-scaled play counts. The core artist is the shared artist with the highest share for both; the outlier is the shared artist deepest in both lists; the gift song is your twin's most played track you haven't heard.

```bash
cd web && npm ci && npm run dev    # npm test · npm run test:e2e
```

## License

[AGPL-3.0-or-later](LICENSE).
