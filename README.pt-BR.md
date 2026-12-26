# TwinScrobble + Gêmeo Musical

[English](README.md) · **Português** · [Español](README.es.md)

Dois projetos num repositório:

1. **[`plugin/`](plugin/)** — *TwinScrobble*, plugin para o **Spotube 6.3+** que envia o que você ouve para o **ListenBrainz** (grátis, o caminho principal) e, se você tiver chave de API, também para o **Last.fm**, ao mesmo tempo.
2. **[`web/`](web/)** — *Gêmeo Musical*, site que acha a pessoa que ouve música como você, com compatibilidade, artistas em comum, o artista "fora da curva", uma "música de presente" e um card PNG para compartilhar.

![Resultado do Gêmeo Musical](docs/result.png)

## Plugin TwinScrobble

### Instalar no Spotube 6.3

No Spotube 6.1 ou 6.2, fique na [versão 0.1.2](https://github.com/joaosnet/spotube-twinscrobble/releases/tag/v0.1.2): as mais novas precisam do Spotube 6.3.

1. No Spotube, abra **Configurações → Plugins** (Gerenciador de plugins) e instale de um destes jeitos:
   - **Pela lista do Spotube:** o Spotube mostra os plugins da comunidade publicados no GitHub; procure **Spotube Twinscrobble**.
   - **Por link:** use **Baixar de URL** e cole `https://github.com/joaosnet/spotube-twinscrobble/releases/latest/download/spotube-twinscrobble.smplug`.
   - **Por arquivo:** baixe `spotube-twinscrobble.smplug` na [página de releases](https://github.com/joaosnet/spotube-twinscrobble/releases/latest) e use **Instalar de arquivo (.smplug)**.
2. Confira as permissões pedidas (Network Requests, Persistent Storage e WebView, sem domínios de cookies) e instale.
3. Na seção **In use**, escolha **TwinScrobble** para o scrobbling (*Logs what you listen to*) e clique em **Entrar**. Depois, a **engrenagem** ao lado abre a mesma tela.

Para atualizar o plugin, instale o arquivo novo e **feche e abra o Spotube**: até reiniciar, ele continua rodando a versão anterior.

### Conectar as contas

![Tela de login do plugin](docs/login.png)

- **ListenBrainz** — crie uma conta grátis em [listenbrainz.org](https://listenbrainz.org/), abra [listenbrainz.org/settings](https://listenbrainz.org/settings/), copie o **User Token** e cole no plugin. O token é conferido em `GET /1/validate-token`.
- **Last.fm (opcional)** — usuário e senha. A senha vai só para o Last.fm (`auth.getMobileSession`) e não fica salva; o plugin guarda só a sessão. Desde 1º de dezembro de 2026 o Last.fm só cria chave de API para assinantes do **Last.fm Pro**, e as versões publicadas deste plugin não trazem chave embutida. Se você tem o Pro, abra *"Usar minha própria conta de API do Last.fm"* e cole a **API key** e o **shared secret** criados em [last.fm/api/account/create](https://www.last.fm/api/account/create).
- Sem o Pro, use só o ListenBrainz. Ele [importa seu histórico do Last.fm](https://listenbrainz.org/settings/import/), e o plugin oficial [Last.fm do Spotube](https://github.com/team-spotube/spotube-plugin-lastfm) usa a chave da equipe do Spotube. O Spotube aceita só um plugin de scrobbling por vez: escolha este para o ListenBrainz ou o oficial para o Last.fm.
- Pode usar só um dos dois. Cada serviço pode ser desconectado sozinho na mesma tela; **Sair** no Spotube desconecta os dois.
- **Depois de conectar**, a engrenagem mostra, em cada serviço, quantas músicas esperam o envio e por que a última tentativa falhou, com **Tentar agora**. **Pausar** deixa de registrar num serviço sem desconectar; o que você ouvir durante a pausa não é enviado depois. Desconectar, ou conectar outra conta, descarta as músicas que ainda esperam.

### Como funciona

- O Spotube chama o plugin quando a faixa conta como scrobble (metade da música ou 4 minutos). Nesse momento o plugin envia **tocando agora** (`playing_now` / `track.updateNowPlaying`) e o **scrobble** (`single` com `listened_at` / `track.scrobble`).
- Os serviços rodam em paralelo e isolados: se um cair, demorar mais de 20 s ou pedir pausa (`HTTP 429` / `X-RateLimit-Reset-In`), o outro continua e o player nunca trava.
- O que não foi entregue fica numa fila por serviço (até 500 faixas) e é reenviado no próximo envio bem-sucedido, ao abrir o Spotube ou em **Tentar agora** — no ListenBrainz como `import`, no Last.fm em lotes de 50 (o Last.fm ignora faixas com mais de 14 dias).
- Todas as chamadas mandam `User-Agent: SpotubeTwinScrobble/<versão> (https://github.com/joaosnet/spotube-twinscrobble)`.
- A tela de login fala com o plugin por dois caminhos: a ponte do WebView e uma leitura periódica da própria página. Assim o login funciona mesmo quando a ponte não fica pronta (o erro *"The app connection is not ready"*).

**Limites conhecidos**

- A API de plugins do Spotube (0.3.0) só avisa o plugin quando a faixa já conta como scrobble; não há aviso no início da música nem quando ela é pulada. Por isso o "tocando agora" aparece a partir desse ponto e dura só o tempo que falta da faixa; na primeira metade da música seguinte, ele fica vazio.
- Token e sessão ficam no armazenamento de plugins do Spotube, sem criptografia própria do plugin. Nunca são escritos em logs.
- O Spotube não tem um lugar onde um plugin possa criar a própria tela (a habilidade `metadata` transformaria o plugin num provedor de catálogo e substituiria o atual). Por isso o gêmeo aparece na aba **Meu gêmeo** da tela do próprio plugin e no site. Essa aba carrega o site de `joaosnet.github.io` com o seu usuário do ListenBrainz depois do `#`, parte do endereço que não vai para o servidor.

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
- **Modo demo**: dados de exemplo para testar tudo mesmo com conta nova. Enquanto o ListenBrainz não calcula as estatísticas de um perfil, o site conta as últimas 1.000 músicas dele. A lista de pessoas parecidas continua vindo do ListenBrainz e pode levar alguns dias numa conta nova.
- **Card PNG** 1080×1350 para compartilhar, e link para o perfil do gêmeo.
- Português e inglês, escolhidos pelo idioma do navegador.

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

## Próximos passos

### Achar o gêmeo dentro do Spotube

- **Feito (0.1.2):** uma aba **Meu gêmeo** na própria tela do plugin (a que abre em **Entrar** e, desde a 0.2.0, na engrenagem), com seu gêmeo, os artistas em comum e a música de presente, sem sair do player.
- **Próximo: uma área "Plugins" no Spotube.** A API de plugins atual (0.3.0) tem quatro habilidades (`metadata`, `audio`, `lyrics`, `scrobble`), e nenhuma deixa um plugin criar uma tela. Vamos propor à equipe do Spotube uma nova habilidade `page`, que não exclui as outras: o plugin declara uma página (título e ícone), e o Spotube reúne as páginas dos plugins instalados num só lugar, por exemplo um item **Plugins** na barra lateral ou o cartão do plugin clicável (relacionado: [team-spotube/spotube#3194](https://github.com/team-spotube/spotube/issues/3194)). O Spotube abre a página no WebView que os plugins já usam. O TwinScrobble a usaria para **Encontrar meu gêmeo**, e outros plugins para as próprias telas. A proposta ainda não foi enviada.

### Spotify junto com ListenBrainz e Last.fm *(em desenho)*

Objetivo: quem ouve no Spotify também acha o seu gêmeo, e quem usa Spotify e Spotube fica com um perfil só, somando os dois.

O que define o desenho:

- O Spotify não tem API de scrobble, e o que você toca no Spotube nunca entra no histórico do Spotify, porque o Spotube busca o áudio em outras fontes.
- Desde fevereiro de 2026, um app do Spotify em modo de desenvolvimento atende no máximo 5 usuários, e o dono precisa do Premium ([TechCrunch](https://techcrunch.com/2026/02/06/spotify-changes-developer-mode-api-to-require-premium-accounts-limits-test-users/), [Spotify](https://developer.spotify.com/blog/2026-07-23-web-api-quota-updates)). A cota estendida exige empresa registrada com 250 mil usuários por mês. Um botão "Entrar com Spotify" para todo mundo fica fora do alcance deste projeto.
- O ListenBrainz já cobre o Spotify de dois jeitos: liga a sua conta do Spotify e registra o que você ouve lá, e importa o arquivo *Histórico de streaming estendido* do Spotify ([adicionar dados](https://listenbrainz.org/add-data/)).

Plano, nesta ordem:

1. **Plugin:** um cartão **Spotify** na tela de entrar, que explica e abre a ligação do Spotify e a importação do histórico no ListenBrainz. Assim, o que você ouve no app do Spotify e no Spotube cai no mesmo perfil do ListenBrainz, que a busca do gêmeo lê. O plugin nunca lida com credenciais do Spotify.
2. **Site:** a mesma dica no formulário ("Ouve no Spotify? Ligue ao ListenBrainz").
3. **Site, "Usar meu arquivo do Spotify":** você escolhe os arquivos JSON da exportação de dados do Spotify. O navegador lê tudo no seu aparelho e não envia nada. O site monta seu perfil de artistas e então:
   - compara com qualquer usuário do ListenBrainz ou do Last.fm;
   - procura candidatos a gêmeo entre os maiores ouvintes dos seus artistas, pelas estatísticas públicas de [ouvintes por artista](https://listenbrainz.readthedocs.io/en/latest/users/api/statistics.html) do ListenBrainz (antes, os nomes dos artistas são ligados aos IDs do MusicBrainz).
4. **Fora do plano:** um login próprio com o Spotify, pelos limites acima. Revemos se o Spotify afrouxar as regras.

Dúvidas em aberto: se os nomes de artistas do arquivo do Spotify batem bem com o MusicBrainz; plays duplicados quando o mesmo histórico vem da ligação com o Spotify e da importação do arquivo; se a ligação do ListenBrainz com o Spotify continua funcionando com as regras de 2026.

Ideias para os próximos passos são bem-vindas pelo [feedback](#feedback).

## Feedback

Ideias, opiniões e problemas são bem-vindos, em português, inglês ou espanhol:

- [Enviar feedback ou ideia](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=feedback.yml)
- [Relatar um problema](https://github.com/joaosnet/spotube-twinscrobble/issues/new?template=bug_report.yml)

Os dois abrem um formulário curto no GitHub (precisa de conta grátis). O site tem esses links no rodapé e abaixo de cada resultado. Nunca cole tokens, senhas ou chaves de API numa issue.

## Licença

[AGPL-3.0-or-later](LICENSE).
