Synand 0.8.0

A maior rodada até agora: todos os recursos guardados da lista entraram, junto com o polimento de fluidez e continuidade. Os recursos novos entre aparelhos exigem a 0.8.0 nos dois; o resto continua funcionando com a 0.7.x, que ignora o que não conhece. Atualize os dois aparelhos.

## Casa e continuidade

Ficam em **Configurações → Casa e continuidade**.

- **Diagnóstico guiado:** confere permissões, acessibilidade, bateria e rede e leva direto ao ajuste.
- **Automações e tarefas:** conectar ao chegar no Wi-Fi de casa, ao ligar no carregador e outras regras; tarefas remotas agendadas e **alarme remoto** que toca no outro aparelho.
- **Gaveta da casa:** pasta compartilhada entre os aparelhos pareados, com backup de fotos para ela.
- **Grupos Casa/Trabalho**, teste de velocidade entre aparelhos, medidor de latência, teste de toque remoto, saúde das baterias e teste de compatibilidade por aparelho.
- **Quiosque/criança** com tempo limite e PIN, **leitura** da tela remota, comandos por voz e **acessibilidade por câmera** (opt-in).
- **Código de barras remoto**, **scanner de documentos em lote**, **Wi-Fi por QR** entre pareados e **controle infravermelho** onde há emissor.
- **Atualizar em lote** e atualização agendada de madrugada; a instalação continua respeitando o Android.

## Na sessão

- **Interfone** por voz durante a sessão, **legendas e tradução** do áudio remoto, **modo cinema**, **macros** de gravar e repetir, **clipe dos próximos 30 segundos**, **timer** para encerrar, **pedir ajuda** com aviso no outro aparelho e **copiar imagem** da tela remota.
- **Gamepad Bluetooth** no controle, com botões e analógico.
- **Clipboard automático** entre aparelhos, desligado por padrão, com filtro de senhas.
- **Brilho sincronizado com o ambiente** e economia de bateria sincronizada.

## Fluidez e conexão

- **Baixa latência** ligada ao pedido de qualidade, **até 120 Hz** em tela rápida, reenvio só das regiões da tela que mudaram e **áudio de baixa latência**.
- **NFC:** encoste numa tag gravada com o código para parear, igual ao QR.
- Primeiros passos em 3 telas, com a privacidade explicada: tudo local, sem nuvem e sem conta.

## Permissões novas, e por quê

- **NFC** — parear encostando na tag.
- **Localização** — última localização do aparelho perdido, só com opt-in explícito; desligada por padrão.
- **Infravermelho** — controle remoto de TV/ar, nos aparelhos que têm emissor.
- **Fotos** — backup de fotos para a gaveta da casa, só com opt-in.
- **Tela cheia** — pedir ajuda e alarme remoto aparecerem em tela cheia quando o Android permite.

## Instalar

Requer Android 13 ou mais novo.

- O pacote do Synand já está registrado na verificação de desenvolvedor do Android.
- Em aparelhos Samsung, desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).

## Limites desta versão

- **NFC é por tag gravada:** o Android não permite mais encostar um aparelho no outro para parear.
- **Segunda tela** é apresentação no outro aparelho, não estende a área de trabalho.
- **Quiosque** fixa a tarefa atual; sem ser dono do aparelho, não trava o Android inteiro.
- **Casa inteligente** descobre itens da rede; controlar luzes exige um hub compatível.
- **Modo avião** não pode ser ligado/desligado por um app comum; a economia de bateria sincroniza.
- **VPN** é detectada e reportada; o Synand não cria túnel próprio.
- **Legendas/tradução** funcionam offline com frases comuns.
- **Inglês ainda parcial:** parte das telas novas continua em português.
- **Backup de fotos** pode precisar da permissão de fotos liberada nas configurações do Android.
- **Grupos** organizam os aparelhos, mas ainda não mudam o comportamento da sessão.
- Esta versão foi testada em emulador e no CI (Android 13 e 17), ainda **não em aparelhos reais**: NFC, interfone, 120 Hz, quiosque e sessão longa precisam da prova nos aparelhos.
