# Synand

Aplicativo Android para ver e controlar um aparelho pelo outro (celular, tablet e Android TV): pelo Wi-Fi de casa, por cabo
USB-C ou direto entre os dois, sem roteador. O mesmo app é instalado nos dois. Sem conta, sem servidor e sem depuração.

> **Requisito:** Android 13 ou mais novo.

As decisões do projeto e as próximas etapas estão em [docs/PROJETO.md](docs/PROJETO.md).

## Como usar

1. Baixe o APK da [última versão](https://github.com/nabikendo/synand/releases/latest), em **Assets**, e instale nos dois
   aparelhos.
2. Em um, toque em **+** e em **Mostrar código**. No outro, em **+** e **Ler código**, e aponte a câmera.
3. No aparelho que será controlado, ligue **Toques à distância** (Acessibilidade).
4. No outro, toque em **Controlar** e confirme a captura na tela do aparelho espelhado.

### Três jeitos de conectar

| Caminho | Quando usar | Como |
| --- | --- | --- |
| **Wi-Fi** | Em casa, os dois na mesma rede | Automático depois de parear |
| **Cabo USB-C** | Wi-Fi ruim ou nenhum | Ligue os dois com um cabo de dados e toque em **Ligar pelo cabo** na tela inicial |
| **Sem roteador** (Wi-Fi Direct) | Em viagem | Em um, **Mostrar código > Conectar sem Wi-Fi**; no outro, **Ler código** |

- O **cabo** usa o modo acessório do Android, sem depuração. O Android pede permissão nos dois aparelhos. Se não ligar, troque nas
  opções de USB qual deles controla a conexão. Nem todo aparelho aceita, e cabos só de carga não servem.
- **Sem roteador**, os aparelhos já pareados desse jeito voltam a se ligar assim: em um, Configurações > **Rede direta deste
  aparelho**; no outro, **Conectar sem Wi-Fi** no menu do cartão.
- Nos três caminhos a conexão é a mesma, criptografada de ponta a ponta. A sessão mostra por onde está passando.

A tela inicial é o painel **Conexões**: cada aparelho tem um cartão com foto ou última imagem da sessão, estado, bateria,
versão e latência, com **Controlar**, **Só ver** e **Touchpad**. Dá para renomear, favoritar, escolher foto, fazer o outro
aparelho tocar e enviar arquivo pelo menu do cartão. Em tablet ou paisagem aparece um painel lateral com este aparelho,
tráfego da última sessão e acessos recentes.

No celular, as abas **Conexões**, **Histórico** e **Perfil** ficam embaixo, com o **+** para parear ao lado. Em janelas maiores elas
vão para o topo; com largura de sobra, como num tablet deitado, viram uma barra lateral, que dá para esconder.

O **Perfil** mostra a bateria, os aparelhos pareados e o tempo em sessão deste aparelho, com o uso
dos últimos sete dias. Ali também se troca o nome que os outros veem.

Durante a sessão, o painel de opções traz zoom com pinça, touchpad (toque clica, segurar arrasta, dois dedos rolam),
controle remoto para TV (D-pad, OK, volume), som do outro aparelho, teclado de quem controla, ponteiro de apresentação,
escurecer a tela do controlado até o brilho mínimo, travar a orientação, captura da tela remota, gravação, janela flutuante (PiP),
envio de arquivos, copiar e colar, inverter quem controla e bloquear e sair. Gestos de três dedos: para a esquerda volta,
para cima vai ao início, para a direita abre os recentes e para baixo as notificações.

Pelo mesmo painel dá para mudar **volume e brilho** do outro aparelho, **abrir um app** dele, usar os **controles de mídia**,
receber aqui as **notificações** de lá, **ler texto, links e QR Codes** da imagem, **anotar** sobre ela (com a pressão da caneta)
e **personalizar a barra** da sessão.

Também tem widget de tela inicial e botão nas Configurações Rápidas para reconectar, código de **convidado** (só ver, expira
em 15 minutos, sem parear), trava do app com digital (vale também para o widget e os atalhos), diagnóstico de Wi-Fi e registro de acessos em **Configurações**.

### Vários aparelhos

- **Dois lado a lado:** no menu do cartão, **Ver com outro ao lado** abre duas sessões na mesma tela.
- **Arrastar:** solte arquivos sobre um cartão ou sobre a imagem da sessão para enviar. Lado a lado ou em tela dividida, a alça no
  canto leva uma foto da tela para o outro aparelho ou app.
- **Continuar em outro aparelho:** passa a sessão adiante sem confirmar a captura de novo. Os três precisam estar pareados entre si.
- **Ajudar:** o seu toque vira um “Toque aqui” animado na tela do outro, e quem toca é a pessoa de lá.
- **Só o som:** ouça aqui o som do outro aparelho, com a tela apagada, ou mande o seu para tocar lá.
- **Histórico das conexões:** atraso em gráfico, dados e bateria gastos em cada sessão.
- **Economia de bateria:** com 20% ou menos em um dos dois, a imagem fica menor e com menos quadros. Dá para deixar sempre ou nunca.
- **Na sua rede:** a tela inicial lista roteador, impressora e outros itens que a rede anuncia, com atalho para a página deles.

### Além do espelho

No menu do cartão, **Câmera, papel e mais** mostra o que o outro aparelho oferece. Os dois precisam da 0.7.0, e convidados não usam nada disto.

- **Câmera:** veja a câmera do outro aparelho, troque de lente, ligue a lanterna, tire foto e grave. Quem está com ele confirma cada vez.
- **Só um app:** a pessoa escolhe qual app mostrar, no lugar da tela inteira. É só para ver.
- **Só comandos:** botões, setas, volume e texto, sem imagem. Com **Comandos por Bluetooth** ligado nos dois (Configurações) e os
  aparelhos pareados também no Bluetooth do Android, funciona sem Wi-Fi.
- **Escanear:** a câmera do outro aparelho fotografa as páginas e devolve um PDF.
- **Imprimir:** mande um PDF ou uma imagem para sair na impressora que o outro aparelho alcança.

Em **Configurações**:

- **Ver pelo navegador:** mostra esta tela num computador da mesma rede, com um código de seis números. Essa página **não é
  criptografada**: use só em redes de confiança. Controlar pelo navegador é uma opção à parte, desligada por padrão.
- **Não Perturbe igual em todos:** ligar ou desligar num aparelho vale nos outros pareados que também usam a opção.
- **Papel de parede por horário:** uma imagem para o dia e outra para a noite, que podem ser enviadas aos outros aparelhos.
- **Protetor de tela:** relógio, data e os aparelhos online com a bateria.

### TVs

- **Android TV / Google TV:** instale o Synand na TV e pareie como qualquer aparelho. No celular aparece o modo **Controle
  remoto**; na TV, a interface aceita navegação por D-pad.
- **Mostrar minha tela na TV:** o cartão da TV tem esse botão. Para a TV abrir sozinha, deixe o Synand aberto nela ou ligue nela os
  **Toques à distância**.
- **TV sem Android** (Samsung Tizen, LG webOS etc.): o Synand só consegue **detectar** a TV na rede e, se souber o endereço
  MAC, **acordá-la** com Wake-on-LAN. Não há como espelhar nem controlar essas TVs: elas não rodam o app nem oferecem esse
  acesso. O MAC pode ser informado no cartão da TV detectada.

### Permissões e por quê

- **Microfone** (`RECORD_AUDIO`): capturar o som que o outro aparelho está tocando. Alguns apps bloqueiam essa captura e
  saem mudos; nesse caso o Synand avisa. Sem a permissão, a sessão funciona sem som.
- **Biometria** (`USE_BIOMETRIC`): trava opcional do app, desligada por padrão.
- **Vibrar** (`VIBRATE`): o “fazer tocar” no outro aparelho.
- **Estado do Wi-Fi e multicast** (`ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`): diagnóstico de rede e detecção de
  TVs. Nenhum dado sai do aparelho.
- **Aparelhos por perto** (`NEARBY_WIFI_DEVICES`, `CHANGE_WIFI_STATE`): só para conectar sem roteador, e só pedida nessa hora. Não é
  usada para saber onde você está.
- **Câmera** (`CAMERA`, `FOREGROUND_SERVICE_CAMERA`): ler o QR Code, escanear e mostrar a câmera a um aparelho pareado, depois do seu
  sim. O Android mostra o indicador de câmera enquanto isso.
- **Bluetooth** (`BLUETOOTH_CONNECT`), **Não Perturbe** (`ACCESS_NOTIFICATION_POLICY`) e **papel de parede** (`SET_WALLPAPER`): só para
  os recursos com esses nomes, desligados por padrão.
- **Reprodução em segundo plano** (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`): o som do outro aparelho continuar com a tela apagada.
- Copiar e colar entre aparelhos é **opt-in** em Configurações e só acontece quando você toca no botão. Arquivos pedem
  confirmação no destino e são salvos em `Downloads/Synand`; capturas em `Pictures/Synand` e gravações em `Movies/Synand`,
  sempre com indicador de gravação nos dois lados.
- **Acesso às notificações:** só se você liberar. Serve para mandar as notificações a quem controla (opção à parte, desligada
  por padrão) e para mostrar o que está tocando. Convidados não recebem nada disso.
- **Lista de apps:** o Synand só vê os apps que aparecem na tela inicial, e só a envia a um aparelho pareado, durante a sessão.
- A leitura de texto usa o ML Kit do Google com o modelo dentro do app, sem internet. O envio de estatísticas de uso dessa
  biblioteca foi retirado.
- Para digitar no outro aparelho, ative o **teclado Synand** nele (Configurações do Synand explica). Ele só escreve o que
  chega do aparelho pareado.

Quando sair versão nova, o próprio app avisa na tela inicial. **Ver novidades** mostra o que muda, e só dali ele baixa e
atualiza, depois de conferir a assinatura. Na primeira vez, o Android pede para autorizar o Synand a instalar apps. Atualize os dois aparelhos.

### Instalar num Samsung com Android 17

- Desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).
- No Brasil, o Android restringe apps de desenvolvedores não registrados. Sem computador, a instalação passa pelo
  [fluxo avançado](https://developer.android.com/developer-verification/guides/faq) do próprio Android, que tem uma espera
  única de 24 horas.
- Se a Acessibilidade mostrar "Configuração restrita", abra as informações do app, toque nos três pontos e escolha
  **Permitir configurações restritas**.

## Desenvolvimento

- `core`: protocolo, criptografia e gestos. Kotlin puro, testado sem Android.
- `app`: captura, vídeo, Acessibilidade e telas.

```sh
./gradlew :core:test :app:assembleDebug
```

O CI também roda os testes de `app/src/androidTest` em emuladores com Android 13 e Android 17. Cabo USB, Wi-Fi Direct, Bluetooth e
captura de som só dá para testar em aparelhos reais.

### Publicar uma versão

1. Escreva a versão nova em [release/versao.txt](release/versao.txt), no formato `MAIOR.MENOR.CORREÇÃO`.
2. Escreva o texto dela em [release/NOTAS.md](release/NOTAS.md). A primeira linha é `Synand` e o número da versão.
3. Junte na `main`. O fluxo **Release estável** roda os testes, gera o APK assinado e publica a versão com ele. Se algo
   falhar, corrija e rode o fluxo de novo em **Actions**.

O fluxo usa dois segredos do repositório (**Settings > Secrets and variables > Actions**): `KEYSTORE_BASE64`, com a chave de
assinatura em base64, e `KEYSTORE_PASSWORD`, com a senha dela. A chave tem que ser sempre a mesma, senão o Android não
instala a versão nova por cima da anterior. Guarde uma cópia fora do repositório, que é público.

Para gerar o APK assinado fora do GitHub, informe `SYNAND_KEYSTORE` (caminho do arquivo) e `SYNAND_KEYSTORE_PASSWORD` ao rodar
`:app:assembleRelease`.

## Ideias para o futuro

A leva guardada (4, 7, 8, 9, 12, 14, 17, 18, 22, 23, 24, 25, 28, 29, 33, 34, 38, 42, 43, 50, 51, 52, 54, 55, 56, 63, 66, 67, 71, 79, 82, 86, 90, 109, 110, 111, 113, 125, 126, 127, 129, 133, 139, 148, 164, 175, 181) entrou na versão nova, junto das 4 rodadas do plano nível Apple/Huawei (`docs/PLANO-NIVEL-APPLE-HUAWEI.md`): fluidez, encostou-conectou, continuidade e identidade/confiança. A entrada é **Configurações → Casa e continuidade**. Aparelho em 0.7.x ignora os recursos novos (capacidade `NEXT`, protocolo continua 1); convidado não recebe nenhum deles.

Limites honestos desta leva:

- **8 (VPN/Tailscale):** o Synand não cria túnel; detecta a VPN/Tailscale ligado, mostra o endereço 100.x e orienta conectar por ele de qualquer rede.
- **25 (segunda tela):** usa a API de apresentação do Android quando há tela secundária; Android comum não estende a área de trabalho como um PC.
- **33 (vários espectadores):** registro de espectadores com limite; captura/controle simultâneos seguem o limite do Android.
- **38 (legendas/tradução):** reconhecimento de voz do Android + tradução offline de frases comuns pt↔en/es; fora da tabela, não inventa tradução.
- **43 (clipe/GIF):** grava os próximos 30 s da sessão e para sozinho; não é buffer retroativo dos últimos 30 s.
- **51 (localização):** só com opt-in e permissão no contexto; última rede/localização, sem rastreamento contínuo escondido.
- **55 (casa inteligente):** descoberta SSDP/mDNS na rede; ação só onde o protocolo do aparelho permite, sem fingir controle de luz sem hub.
- **56 (idiomas):** estrutura `values-en` com navegação e textos novos em inglês; o restante cai para pt-BR até a tradução completa.
- **67 (infravermelho):** só onde há emissor IR; aprendizado limitado ao que o hardware expõe.
- **79 (clipboard automático):** desligado por padrão (opt-in), com anti-loop e bloqueio de senhas/códigos/cartões detectados.
- **113 (NFC):** o Android não tem mais Beam; encostar lê uma tag NDEF com o código de pareamento (tag da casa gravada pelo app) e pareia igual ao QR, com a mesma confirmação.
- **129 (arrastar janela):** transfere a sessão/app entre aparelhos no melhor esforço; o Android não move janela de outro app como um desktop.
- **133 (atualização silenciosa):** agendamento um de cada vez respeitando o instalador do Android e suas confirmações.
- **148 (acessibilidade por câmera):** detecção simples e honesta (piscada/cabeça/sopro); não é controle completo garantido.
- **175 (modo avião):** app comum não alterna o modo avião no Android; sincroniza economia de bateria e abre o ajuste certo.

Permissões novas, só no contexto e explicadas na tela: NFC (113), localização aproximada/precisa (51, opt-in) e infravermelho (67). O alarme remoto usa o relógio do Android (`setAlarmClock`), sem permissão de alarme exato.

Opt-ins locais, todos desligados por padrão e só ligáveis neste aparelho (nenhum recurso remoto liga o seu): área de transferência automática (79), localização se perder (51), legendas ouvindo aqui (38), acessibilidade por câmera (148), interfone (12) e descoberta da casa (55/8). Convidado não recebe nem manda recursos novos.
