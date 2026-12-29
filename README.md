# Synand

Aplicativo Android para ver e controlar um aparelho pelo outro (celular, tablet e Android TV): pelo Wi-Fi de casa, por cabo
USB-C ou direto entre os dois, sem roteador. O mesmo app é instalado nos dois. Sem conta, sem servidor e sem depuração.

> **Requisito:** Android 13 ou mais novo.
>
> **Versão atual:** 0.10.1, com permissões para cada aparelho pareado. Os recursos novos entre aparelhos
> pedem a 0.10.0 em todos; um aparelho mais antigo ignora o que não conhece.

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

O app tem quatro abas:

- **Conexões:** só os seus aparelhos. Cada cartão mostra foto ou última imagem, estado, bateria e atraso, com dois botões:
  **Controlar** e **Só ver**. Os três pontos abrem o resto daquele aparelho: touchpad, câmera, só comandos, enviar arquivo,
  escanear, imprimir, fazer tocar, apelido, favorito e foto. Com mais de quatro aparelhos aparecem a busca e os filtros.
- **Recursos:** o que não é abrir um aparelho, em três grupos: **Com outro aparelho** (gaveta, pedidos, voz, prender em um app,
  grupos e automação), **Neste aparelho** (o que os outros podem fazer aqui, navegador, papel de parede, protetor de tela e
  leitura) e **Conexão e rede** (diagnóstico, sua rede, velocidade, atraso, baterias e compatibilidade).
- **Histórico:** como foi cada sessão e o registro de acessos.
- **Perfil:** bateria, espaço, memória, tempo em sessão e o uso dos últimos sete dias. Ali também se troca o nome que os
  outros veem.

No celular as abas ficam embaixo, com o **+** para parear ao lado. Em janelas maiores elas vão para o topo; com largura de
sobra, como num tablet deitado, viram uma barra lateral, que dá para esconder.

Durante a sessão, o painel de opções deixa volume, brilho, **Só ver** e **Bloquear e sair** à mão e separa o resto em **Controle**,
**Imagem**, **Som e voz**, **Guardar e enviar** e **Sessão**. Ele traz zoom com pinça, touchpad (toque clica, segurar arrasta, dois dedos rolam),
controle remoto para TV (D-pad, OK, volume), som do outro aparelho, teclado de quem controla, ponteiro de apresentação,
escurecer a tela do controlado até o brilho mínimo, travar a orientação, captura da tela remota, gravação, janela flutuante (PiP),
envio de arquivos, copiar e colar, inverter quem controla e bloquear e sair. Gestos de três dedos: para a esquerda volta,
para cima vai ao início, para a direita abre os recentes e para baixo as notificações.

Pelo mesmo painel dá para mudar **volume e brilho** do outro aparelho, **abrir um app** dele, usar os **controles de mídia**,
receber aqui as **notificações** de lá, **ler texto, links e QR Codes** da imagem, **anotar** sobre ela (com a pressão da caneta)
e **personalizar a barra** da sessão.

Também tem widget de tela inicial e botão nas Configurações Rápidas para reconectar, código de **convidado** (só ver, expira
em 15 minutos, sem parear), trava do app com digital (vale também para o widget e os atalhos), diagnóstico de Wi-Fi em **Recursos > Sua rede** e registro de acessos no **Histórico**.

### Vários aparelhos

- **Assistir junto:** enquanto um aparelho controla, até outros três pareados podem ver a mesma tela. Cada um precisa ser aceito por
  quem está com o aparelho, e recebe só a imagem, sem som nem controle. Dá para tirar qualquer um na hora, e todos saem quando a
  sessão de quem controla termina.
- **Dois lado a lado:** no menu do cartão, **Ver com outro ao lado** abre duas sessões na mesma tela.
- **Arrastar:** solte arquivos sobre um cartão ou sobre a imagem da sessão para enviar. Lado a lado ou em tela dividida, a alça no
  canto leva uma foto da tela para o outro aparelho ou app.
- **Continuar em outro aparelho:** passa a sessão adiante sem confirmar a captura de novo. Os três precisam estar pareados entre si.
- **Ajudar:** o seu toque vira um “Toque aqui” animado na tela do outro, e quem toca é a pessoa de lá.
- **Só o som:** ouça aqui o som do outro aparelho, com a tela apagada, ou mande o seu para tocar lá.
- **Histórico das conexões:** atraso em gráfico, dados e bateria gastos em cada sessão.
- **Economia de bateria:** com 20% ou menos em um dos dois, a imagem fica menor e com menos quadros. Dá para deixar sempre ou nunca.
- **Sua rede:** em **Recursos**, lista roteador, impressora e outros itens que a rede anuncia, com atalho para a página deles.

### Além do espelho

Os três pontos do cartão mostram o que o outro aparelho oferece. Os dois precisam da 0.7.0 ou mais nova, e convidados não usam nada disto.

- **Câmera:** veja a câmera do outro aparelho, troque de lente, ligue a lanterna, tire foto e grave. Quem está com ele confirma cada vez.
- **Só um app:** a pessoa escolhe qual app mostrar, no lugar da tela inteira. É só para ver.
- **Só comandos:** botões, setas, volume e texto, sem imagem. Com **Comandos por Bluetooth** ligado nos dois (Configurações) e os
  aparelhos pareados também no Bluetooth do Android, funciona sem Wi-Fi.
- **Escanear:** a câmera do outro aparelho fotografa as páginas e devolve um PDF.
- **Imprimir:** mande um PDF ou uma imagem para sair na impressora que o outro aparelho alcança.

Em **Recursos** (o Não Perturbe fica em **Configurações**):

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
  acesso. O MAC pode ser informado em **Recursos > Sua rede**.

### Permissões e por quê

- **Microfone** (`RECORD_AUDIO`): capturar o som que o outro aparelho está tocando. Alguns apps bloqueiam essa captura e
  saem mudos; nesse caso o Synand avisa. Sem a permissão, a sessão funciona sem som. Também serve aos comandos de voz, às legendas e
  ao interfone, cada um desligado até você ligar.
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

- **NFC** (`NFC`): parear encostando um aparelho no outro, só com as telas de código abertas.
- **Localização** (`ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`): responder “Onde está?” a um aparelho seu, só com a opção
  ligada, e saber o nome do Wi-Fi nas regras de automação. Desligada por padrão. Sem rastreamento contínuo.
- **Infravermelho** (`TRANSMIT_IR`): controle remoto de TV/ar-condicionado, nos aparelhos que têm emissor.
- **Fotos** (`READ_MEDIA_IMAGES`): backup de fotos para a gaveta da casa, pedida quando você liga o backup.
- **Alarmes exatos** (`USE_EXACT_ALARM`): o alarme remoto e as tarefas agendadas tocarem no minuto marcado.
- **Tela cheia** (`USE_FULL_SCREEN_INTENT`): pedir ajuda e alarme remoto aparecerem em tela cheia quando o Android permite.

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
python3 .github/scripts/check-texts.py
```

Todo texto de tela fica em `values/strings.xml` e `values-en/strings.xml`; o segundo comando acusa texto fixo no código.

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

A leva guardada entrou na **0.8.0**, junto das 4 rodadas do plano nível Apple/Huawei
(`docs/PLANO-NIVEL-APPLE-HUAWEI.md`): fluidez, encostou-conectou, continuidade e identidade/confiança. A entrada é
aba **Recursos**. Aparelho em 0.7.x ignora os recursos novos (capacidade `NEXT`, protocolo continua 1);
convidado não recebe nenhum deles.

Saíram da lista por já estarem feitos: 4 (grupos com perfil), 7 (modo cinema), 9 (automações), 12 (interfone), 14 (macros),
17 (timer), 18 (gamepad, mouse e teclado Bluetooth), 22 (teste de velocidade), 23 (atualizar em lote), 24 (backup de fotos),
29 (comandos de voz), 33 (vários espectadores), 34 (pedir ajuda), 42 (tarefas agendadas), 50 (modo leitura), 52 (teste de compatibilidade),
54 (alarme remoto), 56 (inglês), 63 (diagnóstico guiado), 79 (clipboard automático opt-in), 86 (brilho sincronizado com o
ambiente), 109 (baixa latência), 111 (cabo priorizado), 127 (áudio de baixa latência), 164 (copiar imagem da tela remota) e
181 (teste de toque remoto). Também saíram, feitos dentro do que o Android permite e com o limite descrito abaixo: 8, 25, 28,
38, 43, 51, 55, 66, 67, 71, 82, 90, 110, 113, 125, 129, 133, 139, 148 e 175.

Continuam na lista, mantendo o número original:

- **38.** Tradução das legendas — as legendas funcionam; a tradução tinha só uma tabela interna de frases, sem nenhuma tela.
- **126.** Reenviar só a região da tela que mudou — o codificador de vídeo do Android já economiza quando a imagem quase não
  muda, mas o Synand ainda não controla isso por região.

Limites dos recursos concluídos depois da 0.8.0:

- **Vários espectadores (33):** no máximo três além de quem controla, e só na sessão de tela inteira. Todos recebem a mesma
  imagem, na qualidade de quem controla. Quem assiste com a 0.9.0 vê a imagem, mas com o aviso genérico de controle desligado.
- **Reconexão:** se a rede cair, quem vê tenta voltar por 20 segundos e quem é visto mantém a captura por 30, sem mandar
  imagem a ninguém. Só o mesmo aparelho pareado retoma. Vale para a tela inteira, com esta versão nos dois lados; som, câmera,
  um app só e convidado encerram como antes, e legendas e interfone precisam ser ligados de novo.
- **4 (grupos):** o perfil do grupo define qualidade, quadros, som, economia e tela apagada ao abrir a sessão, e dá para
  trocar durante ela. O outro lado ainda limita ao que o codificador dele aguenta.
- **7 (cinema):** esconde os botões; um toque mostra os controles de vídeo, brilho e volume. Apps com proteção de cópia
  continuam pretos ou mudos na captura.
- **9 e 42 (regras e tarefas):** regras de Wi-Fi, bateria e carregador valem enquanto o Synand estiver aberto ou em sessão. O nome
  da rede exige a permissão de localização. Com o app fechado, **Conectar** vira um aviso para tocar.
- **14 (macros):** repetem toques, gestos, botões e textos no mesmo ritmo e nos mesmos lugares da tela, então comece sempre da mesma
  tela. O texto digitado fica guardado neste aparelho, junto da macro.
- **18 (mouse e teclado):** ponteiro, clique, rolagem, botão direito como Voltar, texto e atalhos. O texto só entra no outro
  aparelho com o teclado Synand escolhido nele.
- **24 (backup):** pede a permissão de fotos ao ligar; sem ela, fica desligado. Roda ao abrir o app, no máximo duas vezes por dia, até
  100 fotos por vez e 100 MB por foto. A gaveta guarda até 500 MB. Fotos grandes pedem a versão nova nos dois.
- **29 (voz):** quem entende a fala é o reconhecedor do Android, que pode usar a internet. Mandar a fala de outro aparelho exige
  a opção ligada nele e o Synand na tela.
- **50 (leitura):** lê o texto da imagem e mostra com a letra, o espaço e as cores escolhidas. Letra muito pequena ou enfeitada pode sair errada.
- **56 (idiomas):** português e inglês completos, conforme o idioma do Android ou o escolhido para o app. A resposta que vem do
  outro aparelho chega no idioma dele.

Limites honestos da leva da 0.8.0:

- **8 (VPN/Tailscale):** o Synand não cria túnel; detecta a VPN/Tailscale ligado, mostra o endereço 100.x e orienta conectar por ele de qualquer rede.
- **25 (segunda tela):** usa a API de apresentação do Android quando há tela secundária; Android comum não estende a área de trabalho como um PC.
- **28 (quiosque/criança):** usa a fixação de tela do Android, que a pessoa confirma e pode desfazer. Para exigir a senha na saída, ligue
  essa opção na segurança do Android. O Synand não tem PIN próprio.
- **38 (legendas):** o outro aparelho ouve por perto e o texto aparece aqui, com o reconhecedor de voz do Android e a opção ligada nele.
- **43 (clipe/GIF):** grava os próximos 30 s da sessão e para sozinho; não é buffer retroativo dos últimos 30 s.
- **51 (localização):** só com opt-in e permissão no contexto; última rede/localização, sem rastreamento contínuo escondido.
- **55 (casa inteligente):** descoberta SSDP/mDNS na rede; ação só onde o protocolo do aparelho permite, sem fingir controle de luz sem hub.
- **66 (Wi-Fi por QR):** o QR aparece na tela do outro aparelho. O Android não conta a senha a um app, então você a digita. O código
  contém a senha, como todo QR de Wi-Fi.
- **67 (infravermelho):** só onde há emissor IR; códigos conhecidos e aprendizado limitado ao que o hardware expõe.
- **71 (código de barras remoto):** lê por foto escolhida; ainda não é leitura contínua pela câmera ao vivo.
- **79 (clipboard automático):** desligado por padrão, só com o Synand na tela e até 8.000 letras. Senhas, códigos e cartões detectados ficam de fora.
- **82 (scanner em lote):** as páginas são fotografadas num aparelho e o PDF pronto chega no outro. Não dá para reordenar as páginas depois.
- **90 (gaveta da casa):** cada aparelho tem a sua, em Downloads, e os pareados veem, baixam e guardam nela. Não é uma pasta espelhada.
- **110 (medidor de latência):** mede ida e volta pela rede; não separa o tempo do codificador.
- **113 (NFC):** encoste as costas dos dois aparelhos, um em **Mostrar código** e o outro em **Ler código**. O que mostra precisa aceitar
  emulação de cartão, comum em celulares e rara em tablets. O código vale o mesmo que o QR.
- **125 (120 Hz):** até 120 quadros em tela rápida, conforme a tela e o codificador dos dois aparelhos.
- **129 (arrastar janela):** transfere a sessão/app entre aparelhos no melhor esforço; o Android não move janela de outro app como um desktop.
- **133 (atualização de madrugada):** procura versão nova às 3 h e avisa; instalar sempre pede o toque da pessoa.
- **139 (saúde das baterias):** nível e temperatura dos aparelhos; o dreno comparativo é limitado ao que o Android expõe.
- **148 (rosto):** virar a cabeça, acenar, balançar e soprar, com opt-in e só com o Synand na tela. A piscada não é detectada.
- **175 (modo avião e economia):** um app comum não muda nenhum dos dois; o Synand abre o ajuste certo no outro aparelho.

As permissões são pedidas no contexto e estão em **Permissões e por quê**. Alarmes e tarefas usam o relógio do Android.

Opt-ins locais, todos desligados por padrão e só ligáveis neste aparelho (nenhum recurso remoto liga o seu): área de transferência automática (79), localização se perder (51), legendas ouvindo aqui (38), acessibilidade por câmera (148), interfone (12) e descoberta da casa (55/8). Convidado não recebe nem manda recursos novos.

Cada aparelho pareado tem as próprias permissões, nos três pontos do cartão, em **O que ele pode fazer aqui**: comandar sem sessão aberta e
ver a gaveta começam desligados; guardar na gaveta, que o backup usa, começa ligado. Durante uma sessão aceita com o toque ligado, quem
controla também pode abrir apps e mudar ajustes. Apagar da gaveta, só no próprio aparelho. Ajuda, alarme e tocar funcionam sempre.

Tudo isso foi testado em emulador e no CI (Android 13 e 17), ainda **não em aparelhos reais**: NFC, interfone, mouse e teclado
Bluetooth, voz, 120 Hz, fixação de tela, compatibilidade com aparelho em 0.8.0 e sessão longa precisam da prova nos aparelhos.
