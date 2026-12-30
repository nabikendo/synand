# Synand

Veja e controle um aparelho Android pelo outro — celular, tablet e Android TV — ou pelo computador Windows/Linux,
pelo Wi-Fi de casa, por cabo USB-C ou direto entre os dois, sem roteador. Sem conta, sem servidor, sem depuração.

**Requisito:** Android 13 ou mais novo. **Versão atual:** 0.12.0, também para Windows e Linux (o PC vê e controla o Android).

## O que ele faz

- **Controlar ou só ver** a tela do outro aparelho, com toque, teclado, som, zoom, touchpad e janela flutuante.
- **Até três espectadores** assistindo à mesma sessão, dois aparelhos lado a lado e sessão que continua em outro aparelho.
- **Arquivos, copiar e colar, notificações, câmera, escanear para PDF e imprimir** usando o outro aparelho.
- **Gaveta da casa e backup de fotos** entre os aparelhos, pela rede local.
- **Convidado** só para ver, com código que expira em 15 minutos e sem parear.
- **TV:** controle remoto para Android TV e mostrar a tela do celular nela.
- **Ajudas do dia a dia:** fazer tocar, alarme remoto, tarefas e automações, diagnóstico da rede e widget para reconectar.
- **Do seu jeito:** tema claro, escuro ou AMOLED, tela rápida de 90/120 Hz quando o aparelho oferece, português ou
  inglês, acessibilidade (texto maior, contraste, menos animações), busca global, atalhos no ícone, backup dos
  ajustes e diagnóstico exportável sem dado pessoal. Em **Configurações > Sobre o Synand** ficam versão,
  agradecimentos e as licenças das bibliotecas.

## Instalar e atualizar

1. Baixe o APK da [última versão](https://github.com/nabikendo/synand/releases/latest), em **Assets**, e instale nos dois
   aparelhos. No Windows ou Linux, baixe o instalador (`.exe` ou `.deb`) da mesma página.
2. Quando sair versão nova, o próprio app avisa e atualiza depois de conferir a assinatura. Atualize os dois aparelhos:
   os recursos novos pedem a mesma versão dos dois lados, e aparelho antigo ignora o que não conhece.

Num Samsung, pode ser preciso desligar o **Bloqueador automático** durante a instalação. Se a Acessibilidade mostrar
"Configuração restrita", abra as informações do app, toque nos três pontos e escolha **Permitir configurações restritas**.

## Conectar

1. Num aparelho, toque em **+** e em **Mostrar código**. No outro, **+** e **Ler código**, e aponte a câmera. Também dá
   para parear encostando os dois por NFC, com as telas de código abertas.
2. No aparelho que será controlado, ligue **Toques à distância** (Acessibilidade).
3. No outro, toque em **Controlar** e confirme a captura na tela do aparelho espelhado.

Depois de parear, a conexão é automática no Wi-Fi. Sem Wi-Fi, use um cabo USB-C de dados ou o modo **sem roteador**
(Wi-Fi Direct) em **Mostrar código > Conectar sem Wi-Fi**.

## Privacidade

Tudo fica entre os seus aparelhos, na sua rede: sem conta, sem nuvem e sem servidor. A conexão é criptografada de ponta
a ponta, e cada aparelho pareado tem as próprias permissões — comandar sem sessão aberta e ver a gaveta começam
desligados. Recurso sensível (clipboard automático, localização, legendas, interfone, câmera) é sempre opt-in, desligado
por padrão, e nenhum aparelho liga o opt-in do outro. Convidado só vê a tela e não usa os recursos novos. O backup
de ajustes e o diagnóstico exportado só saem quando você manda, para onde você escolher, sem identidade, aparelhos
pareados, nome, endereço ou rede.

## Permissões e por quê

Pedidas só quando o recurso é usado:

- **Acessibilidade** (Toques à distância): aplicar os toques e botões no aparelho controlado.
- **Câmera:** ler o código de pareamento, escanear e mostrar a câmera a um pareado, depois do seu sim.
- **Microfone:** som do outro aparelho, interfone, legendas e comandos de voz, cada um desligado até você ligar.
- **Notificações:** mostrar aqui as notificações e o que está tocando no outro aparelho, se você liberar.
- **Fotos:** backup de fotos para a gaveta, pedida ao ligar o backup.
- **Localização:** responder "Onde está?" e saber o nome do Wi-Fi nas automações. Desligada por padrão, sem rastreamento.
- **Bluetooth, NFC e infravermelho:** comandos sem Wi-Fi, parear encostando e controle remoto onde há emissor.
- **Biometria e vibrar:** trava opcional do app e o "fazer tocar".

Arquivos pedem confirmação no destino e vão para `Downloads/Synand`; capturas para `Pictures/Synand` e gravações para
`Movies/Synand`, com indicador de gravação nos dois lados. A leitura de texto da tela é local, sem internet.

## Limites honestos

- **TV sem Android** (Samsung Tizen, LG webOS): só detectar na rede e acordar com Wake-on-LAN. Não dá para espelhar nem
  controlar.
- **NFC** pareia por tag com as telas de código abertas; não é encostar e conectar de qualquer tela.
- **Segunda tela** usa a API de apresentação do Android; não estende a área de trabalho como um PC.
- **Quiosque** usa a fixação de tela do Android, que a pessoa confirma e pode desfazer.
- **Modo avião e economia de bateria:** um app comum não muda nenhum dos dois; o Synand abre o ajuste certo.
- **Ver pelo navegador** mostra a tela num computador da mesma rede, mas a página não é criptografada: só em rede de
  confiança. Controlar pelo navegador é opção à parte, desligada por padrão.
- **VPN/Tailscale:** o Synand não cria túnel; detecta o que já está ligado e orienta conectar por ele.
- **Computador:** por enquanto o PC vê e controla o Android; controlar o PC pelo Android ainda não. No Windows, sem
  assinatura paga, o SmartScreen avisa "editor desconhecido" na instalação — é esperado.
- Apps com proteção de cópia podem sair pretos ou mudos na captura, e alguns bloqueiam a captura do som.

## Ideias para o futuro

Continuam na lista, com o número original:

- **38.** Tradução das legendas — as legendas funcionam; a tradução ainda não tem tela.
- **126.** Reenviar só a região da tela que mudou — o codificador já economiza, mas o Synand ainda não controla por região.

O plano de polimento está em [docs/PLANO-NIVEL-APPLE-HUAWEI.md](docs/PLANO-NIVEL-APPLE-HUAWEI.md) e as decisões do
projeto em [docs/PROJETO.md](docs/PROJETO.md).

## Desenvolvimento

- `core`: protocolo, criptografia e lógica. Kotlin puro, testado sem Android.
- `app`: captura, vídeo, Acessibilidade e telas.
- `desktop`: Windows e Linux (Compose Desktop), reusando o `core`.

```sh
./gradlew :core:test :app:assembleDebug
python3 .github/scripts/check-texts.py
```

O CI roda os testes em emuladores com Android 13 e 17 e compila/testa o desktop no Windows e no Linux, gerando os instaladores. Cabo USB, Wi-Fi Direct, Bluetooth e som só se provam em aparelhos
reais.

## Publicar uma versão

1. Escreva a versão em [release/versao.txt](release/versao.txt), no formato `MAIOR.MENOR.CORREÇÃO`.
2. Escreva as notas em [release/NOTAS.md](release/NOTAS.md), começando com `Synand` e o número da versão.
3. Junte na `main`. O fluxo **Release estável** roda os testes, gera o APK assinado e publica a versão.

A assinatura usa os segredos `KEYSTORE_BASE64` e `KEYSTORE_PASSWORD` do repositório. A chave tem que ser sempre a mesma,
senão o Android não instala a versão nova por cima da anterior. Guarde uma cópia fora do repositório, que é público.
