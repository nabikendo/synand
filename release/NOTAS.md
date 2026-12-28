Synand 0.3.1

Versão de correções. Vários recursos da 0.3.0 não funcionavam ou falhavam em silêncio. Atualize os **dois** aparelhos.

## Corrigido

- **Qualidade automática**: a imagem ficava borrada quando a tela do outro aparelho estava quase parada. Agora só cai quando há atraso de verdade.
- **Som do outro aparelho**: chegava, mas não tocava.
- **Gravar sessão**: não gravava. Agora salva em Filmes/Synand e avisa se der errado.
- **Enviar arquivo**: arquivos maiores podiam travar ou aparecer como enviados sem chegar inteiros. O app só diz que enviou depois da confirmação do outro lado e desiste se a conexão cair. Nomes longos mantêm a extensão.
- **Fazer tocar**: o pedido nunca saía deste aparelho.
- **Copiar e colar**: texto muito longo derrubava a conexão. Agora vai até o limite de 64 KB.
- **TV**: no modo controle remoto, as setas e o OK movem o foco na Android TV. TVs detectadas na rede mostram o nome.
- **Widget e botão rápido** abrem o último aparelho que você usou, e não o último que apareceu na rede.
- O aviso de bateria fraca aparece uma vez, os botões da tela inicial não cortam mais o nome e textos trocados em Configurações foram acertados.

## Segurança e privacidade

- **Convidado** não alcança mais o texto copiado, e revogar ou expirar o código encerra a sessão dele.
- **Trava com digital** vale também para o widget, os atalhos e o botão rápido, e fecha de novo depois de 30 segundos fora do app.
- Desparear um aparelho encerra o que ele estiver fazendo aqui.
- "Apagar a tela dele" agora se chama **Escurecer ao máximo**: a tela vai para o brilho mínimo, e quem estiver perto ainda pode enxergar.

## Instalar

Requer Android 14 ou mais novo. A 0.4.0 terá suporte ao **Android 13 ou superior**.

- No Brasil, o Android só instala apps de desenvolvedores não registrados depois de ativar o [fluxo avançado](https://developer.android.com/developer-verification/guides/faq?hl=en), que tem uma espera única de 24 horas.
- Em aparelhos Samsung, desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).

## Limites desta versão

- Testada num emulador com Android 17, ainda não em aparelhos reais. O controle remoto e a detecção de TVs não foram testados numa TV.
- O teclado de quem controla exige ativar e escolher o teclado Synand no aparelho controlado.
- TV sem Android: só detecção e Wake-on-LAN, sem controle nem espelho.
