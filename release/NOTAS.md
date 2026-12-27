Synand 0.3.0

Painel de conexões novo, widgets, TV e a sessão completa: som, teclado, arquivos e muito mais. O mesmo app vai nos dois aparelhos.

## Novidades

- Tela inicial vira o painel **Conexões**: cartões grandes de vidro por aparelho, com foto ou última imagem da sessão, estado, bateria, versão e latência, e ações **Controlar**, **Só ver** e **Touchpad**. Dá para renomear, favoritar, buscar e filtrar. Em tablet ou paisagem, um painel lateral mostra este aparelho, o tráfego da última sessão e os acessos recentes.
- **Liquid Glass** e **Material 3 Expressive** mais presentes em cartões, barras, botões e no widget.
- **Widget** de tela inicial e botão nas **Configurações Rápidas** para reconectar com um toque, e **janela flutuante (PiP)** durante a sessão.
- **TV**: Android TV/Google TV entra como aparelho, com navegação por controle remoto na TV e modo **controle remoto** no celular (D-pad, OK, voltar, início, volume). TV sem Android (Samsung, LG etc.) aparece como detectada na rede e pode ser acordada com Wake-on-LAN se o endereço MAC for conhecido; controlar ou espelhar essas TVs não é possível.
- Na sessão: **zoom com pinça**, **touchpad**, **inverter** quem controla sem parear de novo, **teclado de quem controla**, **som do outro aparelho**, **copiar e colar**, **envio de arquivos** com confirmação no destino, **gravação** com indicador nos dois lados, **captura da tela remota**, **ponteiro de apresentação**, **escurecer ou apagar a tela do controlado**, botões do sistema e gestos de três dedos, **qualidade automática** pela latência, travar a orientação e **fazer o outro aparelho tocar**.
- **Convidado temporário**: código QR só para ver, expira em 15 minutos, sem parear e revogável.
- **Trava com digital** opcional (desligada por padrão), diagnóstico de Wi-Fi, registro de acessos e aviso quando os dois aparelhos estão em versões diferentes.
- Compatível com a 0.2.0: um aparelho ainda na versão anterior continua conectando, só sem os recursos novos.

## Permissões novas e por quê

- **Microfone**: capturar o som que o outro aparelho está tocando (alguns apps bloqueiam essa captura; nesses casos o app avisa). Pedida só quando você liga o som.
- **Biometria**: só para a trava opcional do app.
- **Vibrar**: para o “fazer tocar” no outro aparelho.
- **Estado do Wi-Fi e multicast**: diagnóstico de Wi-Fi e detecção de TVs na rede local.

## Instalar

Requer Android 14 ou mais novo. A próxima versão terá suporte ao **Android 13 ou superior**.

Atualize os **dois** aparelhos: quem já está na 0.2.0 recebe esta versão pelo próprio app, no cartão de atualização da tela inicial. Para aproveitar som, teclado, arquivos e o restante, os dois precisam estar na 0.3.0.

- No Brasil, o Android só instala apps de desenvolvedores não registrados depois de ativar o [fluxo avançado](https://developer.android.com/developer-verification/guides/faq?hl=en), que tem uma espera única de 24 horas.
- Em aparelhos Samsung, desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).

## Limites desta versão

- Testada num emulador com Android 17, ainda não em aparelhos reais.
- O teclado de quem controla exige ativar e escolher o teclado Synand no aparelho controlado.
- TV sem Android: só detecção e Wake-on-LAN, sem controle nem espelho.
- Apagar a tela do controlado escurece ao máximo com uma camada preta; desligar o painel de verdade encerraria a captura.
