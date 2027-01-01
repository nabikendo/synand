# Synand para Windows e Linux

Versão de computador do Synand (módulo `:desktop`, Compose Desktop, reaproveitando
o módulo `:core` — mesmo protocolo v1, mesma criptografia e mesmo pareamento por
QR Code do Android). Publicada desde a 0.11.0: o instalador do Windows (`.exe`)
e o pacote do Linux (`.deb`) saem na mesma página da Release do APK — na
0.13.0, a versão atual, os três arquivos estão lá juntos.

Nesta fase o computador **vê e controla** celular, tablet e TV Android pareados:
vídeo H.264, som AAC, mouse (clique, arrastar, roda, botão direito = Voltar),
teclado físico, Voltar/Início/Recentes/Avisos, qualidade Automática/Nítida/Leve,
copiar e colar entre aparelhos (com opt-in), enviar e receber arquivos (receber
só com confirmação) e notificações do celular durante a sessão (com opt-in).

Ser controlado pelo Android (Android vendo a tela do PC) é uma rodada futura:
no Windows a tela de bloqueio e o UAC não são controláveis por aplicativo comum,
e no Linux Wayland isso exige os portais ScreenCast/RemoteDesktop com
consentimento do usuário.

## Rodar em desenvolvimento

Requer JDK 21.

```bash
./gradlew :desktop:run
./gradlew :desktop:test
```

### Hot Reload e servidor MCP para agentes (experimental)

O projeto já está no Compose Multiplatform 1.13.0, acima do 1.12.0 em que o
servidor MCP do Compose Hot Reload entrou, e o plugin do Hot Reload vem
embutido e ligado por padrão desde o 1.10.0 para quem tem alvo desktop —
nenhum salto de versão foi preciso. Como o módulo `:desktop` é Kotlin/JVM
puro (não é multiplatform), as tarefas são `:desktop:hotRun` e
`:desktop:hotMcpServer`, sem sufixo de alvo.

O `.mcp.json` na raiz do repositório aponta o cliente MCP do agente para
essa tarefa; o agente sobe e derruba o servidor sozinho, e o servidor espera
o aplicativo abrir e reconecta se ele reiniciar:

```bash
# Janela do desktop com Hot Reload (precisa do JetBrains Runtime; o plugin
# foojay no settings.gradle.kts deixa o Gradle baixá-lo sozinho)
./gradlew :desktop:hotRun

# Servidor MCP, se quiser subir na mão para conferir
./gradlew --no-daemon --quiet --console=plain :desktop:hotMcpServer
```

Com isso o agente consegue recarregar o código na janela aberta (`reload`),
tirar foto da tela (`take_screenshot`), ler a árvore semântica
(`get_semantic_tree`), ver os registros e exceções (`get_logs`) e simular
clique, digitação e rolagem — ou seja, conferir se a tela recarregou de
verdade em vez de só compilar. É experimental: nomes e parâmetros das
ferramentas podem mudar entre versões do Compose Hot Reload. No Windows,
se o cliente MCP não executar `./gradlew`, trocar o `command` do
`.mcp.json` para `gradlew.bat` na cópia local. Nada disso entra nos
instaladores nem muda o aplicativo publicado; é só ferramenta de
desenvolvimento. Requer Kotlin 2.1.20+ (o projeto usa 2.5.0) e alvo JVM
compatível com Java 21 ou anterior (o desktop compila para JVM 17, com
toolchain 21).

**Janela v2 (avaliada, não adotada ainda):** as APIs experimentais
`androidx.compose.ui.window.v2` (desde o Compose 1.12.0) permitem escolher
em qual monitor a janela abre (`initialScreenProvider`), centralizar com
tamanho fixo (`WindowPositionProvider.CenteredOnScreen` +
`WindowSizeProvider.Fixed`), pôr tamanho mínimo/máximo e separar o estado
pedido do estado real da janela. A janela atual é uma só, simples
(1180×780 em `Main.kt`), e migrar para uma API experimental só para
centralizar não se paga agora; quando houver necessidade de abrir em outro
monitor ou lembrar a posição, o caminho é trocar `Window`/
`rememberWindowState` pelos equivalentes `v2` com `@OptIn(ExperimentalComposeUiApi::class)`,
sem tocar no resto da tela.

## Gerar instaladores

O jpackage gera o instalador no sistema em que roda:

```bash
# No Windows: instalador .exe
./gradlew :desktop:packageExe

# No Linux: pacote .deb
./gradlew :desktop:packageDeb

# Pasta do aplicativo pronto, sem instalador (qualquer sistema)
./gradlew :desktop:createDistributable
```

- **Windows sem assinatura paga**: o instalador não é assinado, então o
  SmartScreen mostra "editor desconhecido" na primeira instalação; é só tocar
  em "Mais informações" → "Executar assim mesmo". Assinatura (certificado ou
  Azure Trusted Signing) fica para quando fizer sentido pagar.
- **Firewall do Windows**: na primeira execução o Windows pergunta; permitir o
  Synand na rede privada é o que deixa o celular encontrar o computador.
- **AppImage (Linux)**: o jpackage não gera AppImage; isso fica para uma rodada
  futura, com um script a partir de `createDistributable`. Até lá, o `.deb`
  cobre a instalação no Linux.
- Os instaladores levam a JVM embutida, então ninguém precisa instalar Java.

## Licenças

O vídeo e o som são decodificados com FFmpeg (builds padrão do Bytedeco,
**LGPL v3**; o classificador `-gpl` não é usado e não há x264 — o computador
só decodifica).

Os avisos acompanham os instaladores: `desktop/resources/common/licencas/`
entra no `.exe` e no `.deb` (via `appResourcesRootDir` no
`desktop/build.gradle.kts`) e fica na pasta de recursos do aplicativo
instalado, com `AVISOS.txt` (o que é redistribuído, em que versão, onde está
o código-fonte correspondente e a receita de compilação do Bytedeco) e os
textos completos `LGPL-3.0.txt`, `GPL-3.0.txt` (a LGPL v3 incorpora a GPL v3)
e `Apache-2.0.txt` (JavaCPP e presets do Bytedeco). Ao trocar a versão do
FFmpeg no `gradle/libs.versions.toml`, atualizar a versão citada no
`AVISOS.txt` na mesma mudança.

## CI e publicação dos instaladores

O job `desktop` do CI (`.github/workflows/ci.yml`) já roda no Windows e no
Linux a cada push na `main` e em cada PR: testa e compila o desktop
(`:desktop:test :desktop:compileKotlin`) e gera o instalador de cada sistema
(`:desktop:packageExe` no Windows, `:desktop:packageDeb` no Linux, com
`fakeroot`), guardando os dois como artefatos `synand-desktop-*`. O jpackage
precisa rodar no sistema de destino, por isso um job por sistema.

Na publicação, o workflow **Release estável** reaproveita esses artefatos:
depois do APK, ele inclui `Synand-<versão>.exe` e `synand_<versão>_amd64.deb`
na mesma página da Release (se a página já tiver o APK, só entra o que
faltar). Publicar continua sendo juntar na `main` uma versão nova em
`release/versao.txt` com as notas em `release/NOTAS.md` — o Release só
dispara com mudança em `release/**` (ou no próprio workflow dele), então um
push só de documentação roda o CI, mas não publica versão nenhuma.
