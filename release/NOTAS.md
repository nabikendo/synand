Synand 0.12.0

Versão de padronização: o Synand ganhou o conjunto de ajustes e telas comuns aos outros apps, sem mudar o protocolo de conexão. Instala por cima da 0.11.0, sem perder os aparelhos pareados, e continua conversando com aparelhos na 0.11.0 e na 0.10.1 — aparelho antigo só ignora o que não conhece. Para usar os recursos novos dos dois lados, atualize os dois aparelhos. Nenhuma permissão nova foi pedida.

## O que mudou

- **Tela rápida 90/120 Hz**: o app e a sessão pedem a maior taxa que a tela oferece, até 120 Hz, com ajuste para desligar. Tela de 60 Hz ou economia de bateria do Android ligada não pede nada.
- **Sobre e Agradecimentos**: em **Configurações > Sobre o Synand** ficam versão, o que o app é, agradecimentos, licenças reais das bibliotecas, link do GitHub, novidades da versão, privacidade, permissões explicadas e feedback. O desktop ganhou o mesmo nos Ajustes.
- **Novidades ao atualizar**: aviso único depois da atualização, com link para as notas da versão.
- **Tema**: do Android (claro/escuro), claro, escuro ou **AMOLED** preto puro, no Android e no desktop.
- **Acessibilidade**: reduzir animações, texto maior e contraste alto dentro do app, além do que já seguia o Android.
- **Backup e restauração dos ajustes** em arquivo escolhido por você, sem permissão nova. Identidade, aparelhos pareados, biometria e opt-ins sensíveis não vão no arquivo nem voltam dele.
- **Diagnóstico exportável sem dado pessoal** (versões, contagens e estados; sem nome, endereço ou rede). O feedback manda esse diagnóstico junto, para o app que você escolher.
- **Privacidade na tela** opcional, desligada por padrão: fora de capturas e da tela de recentes.
- **Busca global** de aparelhos e telas/ajustes, **atalhos fixos no ícone** (mostrar código, ler código, buscar) e **link de pareamento compartilhável** — quem abre confirma antes de parear, nunca pareia sozinho; o código vale uma vez só e expira em poucos minutos.
- **Idioma** português, inglês ou o do Android, nas Configurações. O desktop continua só em português.
- **Sons e vibração configuráveis** ao parear e conectar (vibração ligada e som desligado por padrão).

## Instalar

- **Android:** requer Android 13 ou mais novo; o arquivo é o `Synand-0.12.0.apk`, nos **Assets** desta versão. Quem já usa recebe pelo próprio app, depois da conferência da assinatura. Em aparelhos Samsung, pode ser preciso desligar o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).
- **Windows e Linux:** os instaladores do desktop (`.exe` e `.deb`) acompanham esta versão nos **Assets**; a Java já vai embutida. No Windows o instalador ainda não tem assinatura paga, então o SmartScreen mostra **"editor desconhecido"** — toque em **Mais informações** e **Executar assim mesmo**. Na primeira execução, permita o acesso à rede local no firewall, senão o computador não enxerga o celular.

## Limites desta versão

- O PC continua **vendo e controlando o Android**; controlar o PC pelo Android ainda não existe. Não há AppImage nem atualização automática do desktop.
- Esta versão foi testada no CI (Android 13 e 17 em emulador, e compilação/instaladores no Windows e Linux), **ainda não em aparelhos reais nem em computador Windows/Linux de verdade**. Tema AMOLED, taxa da tela, atalhos do ícone, link de pareamento, backup/restaurar, idioma e privacidade na tela são os pontos a conferir no uso real.
