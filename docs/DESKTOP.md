# Synand para Windows e Linux

Versão de computador do Synand (módulo `:desktop`, Compose Desktop, reaproveitando
o módulo `:core` — mesmo protocolo v1, mesma criptografia e mesmo pareamento por
QR Code do Android).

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
- **AppImage (Linux)**: o jpackage não gera AppImage; isso entra na rodada de
  lançamento com um script a partir de `createDistributable`. Até lá, o `.deb`
  cobre a instalação no Linux.
- Os instaladores levam a JVM embutida, então ninguém precisa instalar Java.

## Licenças

O vídeo e o som são decodificados com FFmpeg (builds padrão do Bytedeco,
**LGPL v3**; o classificador `-gpl` não é usado e não há x264 — o computador
só decodifica). Ao distribuir os instaladores, acompanhar os avisos de licença
do FFmpeg/LGPL.

## CI Windows/Linux (pendente de aplicar no workflow)

O CI atual compila e testa o Android e o `core`. Para compilar o desktop e
gerar os instaladores a cada versão, acrescentar ao workflow um job por
sistema (o jpackage precisa rodar no sistema de destino). Trecho pronto para
colar em `.github/workflows/ci.yml` — e, na rodada de lançamento, o mesmo job
anexa `Synand-*.exe` e o pacote Linux na Release; assets extras não quebram o
atualizador interno do Android:

```yaml
  desktop:
    name: Desktop (${{ matrix.os }})
    runs-on: ${{ matrix.os }}
    strategy:
      fail-fast: false
      matrix:
        os: [windows-latest, ubuntu-latest]
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '21'
      - name: Testes e compilação do desktop
        run: ./gradlew :desktop:test :desktop:compileKotlin
      - name: Instalador Windows (.exe)
        if: runner.os == 'Windows'
        run: ./gradlew :desktop:packageExe
      - name: Pacote Linux (.deb)
        if: runner.os == 'Linux'
        run: ./gradlew :desktop:packageDeb
      - uses: actions/upload-artifact@v4
        with:
          name: synand-desktop-${{ runner.os }}
          path: desktop/build/compose/binaries/main/**
          if-no-files-found: error
```
