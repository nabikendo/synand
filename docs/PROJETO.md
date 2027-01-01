# Decisões do projeto

## O que foi definido

| Assunto | Decisão |
| --- | --- |
| Aparelhos | Celular, tablet, Android TV e computador Windows/Linux |
| Uso | Pessoal: APK no Android e instalador `.exe`/`.deb` no computador, na mesma Release |
| Rede | Mesmo Wi-Fi, cabo USB-C ou Wi-Fi Direct |
| Função | Ver e controlar: entre Android, nos dois sentidos, um por vez; o computador por enquanto só vê e controla o Android |
| Confirmação | A pergunta do Android aparece a cada sessão |
| Pareamento | QR Code uma vez, depois automático |
| Som | Vai junto, com escolha de onde sai |
| Digitação | Teclado de quem controla ou o da imagem |
| Tela do aparelho espelhado | Brilho normal ou reduzido, à escolha |
| Jogos | Simples, com o toque da Acessibilidade |
| S Pen | Toque comum nos apps; pressão só nos desenhos do próprio Synand |
| Depuração | O app não usa depuração, nem sem fio, por enquanto |
| Extras | Copiar e colar, enviar arquivos, foto e gravação da tela |
| Aparência | Expressivo (Material 3 Expressive) ou Vidro (barras translúcidas), à escolha |

## Etapas

1. **Ver e controlar** (0.2.0): pareamento, vídeo, toque com vários dedos, botões do sistema, brilho reduzido, modo só ver,
   bloquear e sair, qualidade da imagem, atalhos no ícone e as duas aparências.
2. **Painel Conexões, widgets e TV**: cartões ricos com foto/última imagem/bateria/latência, apelidos, favoritos, busca,
   painel de estatísticas, widget, botão rápido, PiP, Android TV com controle remoto e detecção de TVs sem Android.
3. **Sessão completa**: zoom, touchpad, som do outro aparelho, teclado de quem controla, inverter, copiar e colar opt-in,
   arquivos com confirmação, captura, gravação com indicador nos dois lados, ponteiro, tela do controlado no brilho mínimo, gestos de
   três dedos, qualidade automática, bateria e “fazer tocar”, diagnóstico de Wi-Fi, registro de acessos, aviso de versão
   desencontrada e convidado temporário só ver.
4. **Correções** (0.3.1): som, gravação, arquivos, fazer tocar, qualidade automática, D-pad na TV, trava do app e convidado.
5. **Uso diário** (0.4.0): notificações, mídia, volume, brilho e apps do outro aparelho, cursor com rastro, leitura de texto,
   links e QR, anotação com caneta, barra personalizável, saúde no cartão, aviso de aparelho novo, troca de chaves e Android 13.
6. **Vários aparelhos** (0.5.0): cabo USB-C e Wi-Fi Direct, dois lado a lado, passar a sessão, arrastar arquivos, modo ajuda, só o
   som, tela na TV por convite, economia de bateria, histórico com gráfico, itens da rede de casa e ícone novo.
7. **Perfil e novidades** (0.6.0): perfil do aparelho com nome próprio e tempo em sessão, novidades antes de baixar, números grandes,
   botões que reagem ao toque e itens agrupados.
8. **Vidro e navegação** (0.6.1): Vidro com fundo liso, abas com botão + e layout próprio para tablet.
9. **Além do espelho** (0.7.0): câmera, só um app, só comandos com Bluetooth de reserva, navegador, imprimir e escanear, Não Perturbe igual
   em todos, papel de parede por horário e protetor de tela.
10. **Computador** (0.11.0): Synand para Windows e Linux (Compose Desktop, reusando o `core`), vendo e controlando o
    Android pareado — vídeo H.264 e som AAC decodificados com FFmpeg, mouse e teclado físico, arquivos, copiar e colar
    e notificações com opt-in. Desde então os instaladores `.exe` e `.deb` acompanham o APK na mesma Release (versão
    atual: 0.13.0). Controlar o computador pelo Android continua sendo uma rodada futura. Detalhes em
    [DESKTOP.md](DESKTOP.md).

Próximas versões, pelos números da [lista de ideias](DESENVOLVIMENTO.md#ideias-para-o-futuro):

- **Sem data:** 25, mostrando só conteúdo do Synand. Estender a tela com outros apps exigiria depuração.

## Como funciona

- **Conexão:** TLS 1.3 com certificado dos dois lados. Cada aparelho cria a própria chave, e o QR Code leva a impressão
  digital dela e uma senha de uso único que expira em 5 minutos. Depois disso, só aparelhos pareados conectam.
- **Cabo:** modo acessório do Android (AOA), o mesmo de carros e docas, sem depuração. Quem comanda o cabo pede ao outro para virar
  acessório do Synand. Pelo canal passa um túnel que leva várias conexões ao mesmo tempo, cada uma com limite próprio de dados à
  espera, e dentro dele vai o mesmo TLS do Wi-Fi: ligar o cabo não dá acesso a quem não está pareado.
- **Wi-Fi Direct:** um aparelho cria a rede com nome e senha aleatórios, que vão no QR Code e ficam guardados no par. Trocar as
  chaves troca também essa rede. Endereços de cabo e de rede direta nunca substituem o do Wi-Fi no cadastro.
- **Vídeo:** captura do Android em H.264, até 60 quadros por segundo, no tamanho da tela de quem assiste. Quando o Wi-Fi
  não acompanha, o app descarta quadros e reduz a qualidade em vez de acumular atraso.
- **Toque:** serviço de Acessibilidade que só faz gestos. Ele não lê o conteúdo da tela e só aceita toques durante uma
  sessão confirmada.
- **Protocolo:** a versão continua 1. Recursos novos são mensagens e campos opcionais no fim do `Hello`/`Welcome`; um aparelho
  na 0.2.0 ignora o que não conhece e a sessão básica continua funcionando nos dois sentidos.
- **Som:** captura da reprodução (`AudioPlaybackCapture`) codificada em AAC. Apps podem bloquear a captura; aí o som sai mudo
  e o Synand avisa, em vez de fingir que funciona.
- **Teclado:** um IME próprio no aparelho controlado escreve o texto enviado por quem controla. Exige escolher o teclado
  Synand no destino; sem isso, o texto não entra.
- **Permissões por aparelho:** todo pedido que não é da sessão passa por `Graph.onFeature`, venha pela conexão que vier, e segue a regra
  de `featureRule`, no `core`. A escolha fica só no aparelho que recebe e nunca vem da rede. Pedido novo que mexa no aparelho ou mostre
  dados entra nessa regra; os que só chamam atenção ficam livres, para um pedido de ajuda nunca falhar.
- **Convidado:** senha temporária de 15 minutos no QR, só ver, sem parear e sem salvar o aparelho. Revogar ou expirar encerra também a sessão
  em andamento.
- **Convite:** um aparelho pareado pode pedir para o outro abrir a tela ou o som dele. Quem mostra a tela ainda confirma a captura.
  Convidado não convida.
- **Passar a sessão:** só quem está controlando pode, e só para um aparelho pareado com o espelhado. A autorização vale uma vez e
  por um minuto. A captura não reinicia, só o destino do vídeo muda.
- **Notificações e mídia:** um serviço de acesso às notificações, que a pessoa libera nas configurações do Android. As
  notificações só saem com a opção ligada, numa sessão confirmada e nunca para convidado. As permanentes, os resumos de grupo e as
  secretas ficam de fora. Sem o acesso, os botões de mídia ainda funcionam como teclas.
- **Volume e brilho à distância:** o volume muda de verdade; o brilho vale só até o fim da sessão, sem mexer na configuração.
- **Leitura da tela:** ML Kit com o modelo dentro do app e ZXing para QR. O transporte de estatísticas do ML Kit é removido no
  manifesto. Só abre `http` e `https`, com o endereço inteiro à vista.
- **Troca de chaves:** cria outra identidade e esquece todos os pares. A chave nova não é apresentada pela antiga, porque isso não
  protegeria se a antiga tivesse vazado.
- **Nome e tempo em sessão:** o nome escolhido no perfil vai na apresentação do protocolo; sem escolha, vale o do Android. O tempo
  soma sessões vistas e mostradas, sem contar em dobro as simultâneas. Fica só no aparelho e some com o registro de acessos.
- **Câmera e só comandos:** sessões sem captura de tela. Como o Android não pergunta nada nesses casos, o próprio Synand pergunta a cada
  sessão. Convidados são recusados.
- **Só um app:** a escolha é da janela do próprio Android. A sessão não aceita toques: a posição na imagem do app não é a da tela.
- **Bluetooth:** último recurso, e só para comandos. Por ele passa o mesmo túnel do cabo, com o mesmo TLS dentro. Pedir a tela por
  Bluetooth é recusado.
- **Navegador:** servidor HTTP próprio, ligado só enquanto a pessoa mostra a tela. Pede um código novo a cada vez, trava depois de erros
  seguidos, aceita só endereços da rede local e confere origem e destino do pedido. A imagem vai em JPEG. É a única parte do Synand sem
  criptografia, porque o navegador não confiaria no certificado; a tela avisa isso.
- **Imprimir e escanear:** usam o envio de arquivos de sempre, com confirmação no destino. A impressão abre a janela do Android.
- **Não Perturbe e papel de parede:** cada aparelho escolhe receber. Uma mudança recebida não é reenviada, para não ficar em círculo.
- **TV sem Android:** descoberta SSDP/UPnP (o nome vem de um pedido HTTP feito só à própria TV) e Wake-on-LAN quando há MAC conhecido ou informado. Sem controle nem espelho:
  essas TVs não executam o app.
- **Computador:** o módulo `:desktop` reusa o `core` — mesmo protocolo v1, mesma criptografia e mesmo pareamento por QR
  do Android — e só decodifica o vídeo e o som (FFmpeg do Bytedeco, LGPL v3, sem x264). Os instaladores levam a JVM
  embutida e são gerados no CI, um job por sistema; o workflow de Release os anexa à página da versão. Ver
  [DESKTOP.md](DESKTOP.md).

## Aparência

- As cores vêm do papel de parede, em claro e escuro, nos dois estilos.
- **Expressivo** usa os componentes, as formas e as molas do Material 3 Expressive.
- **Vidro** fica só no que flutua: botões do topo e barra de abas. O fundo é liso e os cartões são opacos; formas coloridas atrás
  de cartões translúcidos deixavam a tela poluída. O vidro é bem fosco, para o que passa atrás virar cor e não forma. Com o
  contraste aumentado no Android, o app volta ao Expressivo, que é opaco. No emulador também: sem GPU de verdade, o desfoque saía
  preto e levava segundos por quadro. A escolha continua guardada e vale nos aparelhos. O conteúdo é desenhado direto na tela; a
  camada do desfoque guarda só uma cópia para as barras, então uma falha dela nunca apaga a tela.
- **Efeitos do Vidro** (`LiquidExtras.kt`, adaptados do Material Glass, Apache 2.0): segurar ou arrastar na barra levanta uma gota que
  acompanha o dedo e abre a aba onde ele soltar; o menu do **+** sai do botão como uma gota; o conteúdo perde o foco aos poucos no
  topo. Na economia de bateria ficam de fora, e a gota e o menu também com animações reduzidas; o vidro de sempre continua.
- **Tela inicial enxuta:** só o que está acontecendo e os aparelhos. Cada cartão tem dois botões e uma linha de estado; o que é de
  um aparelho vai para os três pontos dele, e o que não é vai para **Recursos**. Recurso novo entra num desses dois lugares.
- **Navegação** pelo espaço da janela, não pelo tipo de aparelho, como nas orientações da Apple para iPadOS: abas embaixo até
  600 dp de largura (ou com menos de 480 dp de altura), abas no topo acima disso e barra lateral a partir de 900 dp, que a pessoa
  pode trocar pelas abas. As abas só navegam (**Conexões**, **Recursos**, **Histórico** e **Perfil**); os jeitos de parear ficam no **+** ou, na barra lateral, numa seção própria.
- Sobre o vídeo, o vidro é transparente e sem desfoque. O vídeo vai direto para a tela, sem passar pelo app, e desfocá-lo
  custaria atraso.
- O desenho do aparelho acende quando ele está no Wi-Fi. O estado também aparece escrito.

## Ideias do Orbit

O [Orbit](https://github.com/ashhart/Orbit) controla computadores pelo iPhone e pelo iPad. O repositório não tem licença,
então serviu só de referência: nenhum código ou imagem veio de lá.

- **Já no Synand:** cartão com o desenho do aparelho e o estado dele, modo só ver, bloquear ao sair, qualidade da imagem,
  atalhos, zoom com pinça só na imagem, celular como touchpad, última imagem da tela no cartão, foto de fundo, trava do app
  com digital e janela flutuante.
- **Não se aplicam:** terminal SSH, Tailscale e pastas de aparelhos.

## Atualização

- Ao abrir, no máximo a cada 12 horas, o app consulta a Release mais recente no GitHub. Havendo versão nova, um cartão na
  tela inicial avisa, com **Ver novidades** e **Mais tarde** (que cala o aviso daquela versão por um dia). A tela de novidades
  mostra as notas da Release, sem a parte de instalação, e é o único lugar que baixa. Em
  Configurações dá para procurar na hora.
- Atualizar baixa o APK da Release, confere tamanho, resumo informado pelo GitHub e assinatura igual à do app instalado, e
  abre o instalador do Android. Nada instala sozinho. Para isso o app pede a permissão de instalar apps
  (`REQUEST_INSTALL_PACKAGES`); o Android pergunta na primeira vez.
- É o mesmo padrão do SGE Diário e do EducLib. A lógica de versão, intervalo e leitura da Release fica no `core`, testada
  sem Android.

## Limites do Android

- Apps protegidos, como os de banco e de filmes, aparecem com a tela preta, e alguns também bloqueiam a captura do som.
- Escurecer ao máximo é só brilho mínimo: quem está perto ainda pode enxergar. Uma camada preta apareceria também na
  imagem transmitida, e desligar o painel encerraria a captura.
- Travar a orientação usa uma camada invisível sobre a tela; alguns apps ignoram e giram mesmo assim.
- A gravação grava a tela de quem controla (com a imagem remota), não o vídeo puro do outro aparelho.
- Legenda e faixa de áudio só aparecem nos controles de mídia quando o player as oferece ao Android; muitos não oferecem.
- O Android pode esconder o conteúdo de notificações com códigos de verificação.
- O cursor e o ponteiro desenhados no aparelho controlado também aparecem na imagem transmitida.
- Bloquear o aparelho espelhado encerra a captura.
- Um toque de verdade na tela espelhada interrompe o gesto feito à distância.
- O cabo depende de o aparelho aceitar o modo acessório e de um cabo de dados. Alguns fabricantes desligam esse modo.
- Escolher só um app na captura existe a partir do Android 14.
- A câmera remota não aparece como webcam em outros apps, e o Android a desliga se outro app a tomar.
- O app não consegue ler o papel de parede atual nem trocar o tema do Android; o tema por horário vale só no Synand.
- O protetor de tela é ligado pela pessoa nas configurações do Android, e nem todo celular oferece essa opção.
  No escuro, versões novas do Android podem trocá-lo pelo relógio de pouca luz do próprio sistema.
- Aproximar para conectar (NFC) não existe: o Android retirou o Beam, e muitos tablets nem têm NFC.
- O app usa API alvo 36. Ao passar para a 37, será preciso pedir a permissão `ACCESS_LOCAL_NETWORK`.
