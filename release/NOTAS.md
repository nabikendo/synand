Synand 0.11.0

Agora o Synand também roda no computador: **Windows e Linux** veem e controlam o celular ou tablet Android, na mesma rede de casa, sem conta e sem servidor. No Android, esta versão instala por cima da 0.10.1 e continua conversando com aparelhos na 0.10.1.

## Synand no computador

- Baixe o instalador nos **Assets** desta versão: `.exe` para Windows ou `.deb` para Linux. A Java já vai embutida, não precisa instalar nada antes.
- Ao abrir, o computador mostra um código QR: no celular, toque em **+** e **Ler código** para parear. Depois disso, ele encontra o aparelho sozinho na rede e reconecta pelo último endereço.
- Sessão completa: imagem e som do Android, mouse (clique, arrastar, roda para rolar, botão direito volta), teclado físico digitando direto, botões **Voltar**, **Início**, **Recentes** e **Avisos**, modo só ver, qualidade Automática/Nítida/Leve e latência na tela.
- Copiar e colar entre computador e celular, enviar arquivo e receber só com a sua confirmação, e notificações do celular durante a sessão — tudo opt-in, desligado até você ligar.
- A identidade do computador fica salva com permissão restrita, e cada aparelho pareado continua com as próprias permissões da 0.10.1.

## Instalar

- **Android:** requer Android 13 ou mais novo. Instala por cima da 0.10.1, sem perder os aparelhos pareados. Quem já usa recebe pelo próprio app. Em aparelhos Samsung, desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).
- **Windows:** o instalador ainda não tem assinatura paga, então o SmartScreen mostra **"editor desconhecido"**. É esperado nesta fase: toque em **Mais informações** e **Executar assim mesmo**. Na primeira execução, o firewall do Windows pode pedir permissão para a rede local — permita, senão o computador não enxerga o celular.
- **Linux:** instale o `.deb` normalmente. Se o aparelho não aparecer, confira se o firewall libera a descoberta na rede local.

## Limites desta versão

- Por enquanto o PC **vê e controla o Android**. Controlar o PC pelo Android ainda não existe — é uma rodada futura.
- Ainda não há AppImage nem atualização automática do desktop; versão nova do computador se baixa aqui de novo.
- O instalador é grande (cerca de 250 MB) porque leva a Java e os decodificadores de vídeo e som embutidos.
- Esta versão foi testada no CI (Android 13 e 17 em emulador, e compilação/instaladores no Windows e Linux), **ainda não em computador Windows/Linux e aparelhos reais**. Se algo falhar no pareamento, na imagem ou no som, é esse o risco conhecido desta primeira versão desktop.
