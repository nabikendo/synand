# Synand — Plano “nível Apple/Huawei”

Objetivo: o Synand parecer mágica, como o ecossistema da Apple (Continuidade) e o da Huawei (Super Device). Não é ter mais funções: é encostou-conectou, começou num aparelho e continua no outro, nada pede configuração duas vezes.

Princípio: cada rodada abaixo é polimento e continuidade, separada da [lista de ideias](DESENVOLVIMENTO.md#ideias-para-o-futuro). Os números entre parênteses são os itens já guardados na lista de ideias.

## Rodada 1 — Fluidez (a sensação)
- Modo baixa latência (109) + medidor detalhado rede/codificação/exibição (110) + teste de toque real (181): medir antes de otimizar, meta de ponta a ponta abaixo de 80 ms em casa.
- Codificação por região (126): só reenviar o que mudou na tela.
- Modo 120 Hz (125) em aparelhos com tela rápida.
- Áudio de baixa latência (127) sincronizado com o vídeo.
- Animações consistentes em todas as transições (abrir sessão, trocar de aparelho, cartões), com física de mola do Material 3 Expressive; nada “pula” de tela.
- Toque preditivo local: o cursor/toque aparece na hora enquanto o comando viaja.

## Rodada 2 — Encostou, conectou (zero fricção)
- Sessão por NFC (113): encostar um aparelho no outro conecta/pareia.
- Aproximação por Bluetooth/Wi-Fi: aparelho pareado perto aparece no cartão já “pronto”, conexão em 1 toque, sem lista de busca.
- Cabo USB-C detectado e priorizado automaticamente (111).
- Reconexão invisível: Wi-Fi oscilou, a sessão volta sozinha sem diálogo de erro; só avisa se ficar fora por muito tempo.
- Diagnóstico guiado (63): permissões, acessibilidade, bateria e rede testados e corrigidos com um toque, por fabricante (Samsung/Xiaomi/etc.).

## Rodada 3 — Continuidade (começou aqui, continua lá)
- Arrastar janela/sessão entre aparelhos (129) e transferir sessão sem cair.
- Área de transferência automática opt-in (79) e copiar imagem da tela remota (164).
- Gaveta de arquivos da casa (90) sincronizada na rede local.
- Compartilhar Wi-Fi por QR (66) e sincronizar Não Perturbe/tema/papel de parede.
- Atualização silenciosa da casa (133): aparelhos atualizam de madrugada, um de cada vez.

## Rodada 4 — Identidade e confiança
- Consistência visual total: mesmo Liquid Glass, tipografia, ícones e espaçamentos em app, widget, tile, PiP e TV.
- Onboarding de primeira abertura em 3 telas, sem jargão, terminando já conectado.
- Textos de permissão e avisos em linguagem humana, sempre com o porquê.
- Acessibilidade total (148): comandos por piscada/cabeça/sopro — o “nível Apple” também é inclusão.
- Página de privacidade clara: 100% local, sem conta, sem nuvem (prepara a ficha da Play Store).

## Como medir se chegou lá
- Tempo do toque no cartão até a imagem responder: meta < 2 s.
- Latência de ponta a ponta em casa: meta < 80 ms (medida pelo item 181).
- Pareamento de aparelho novo: meta < 30 s, sem abrir Configurações do Android mais de uma vez.
- Sessão de 1 hora sem queda perceptível em Wi-Fi doméstico comum.
- Teste com uma pessoa não técnica: ela conecta e controla sem ajuda.

## Fora do plano (de propósito)
- Nuvem, conta, servidor: o diferencial é ser local e privado.
- Copiar marcas/visuais da Apple/Huawei: a referência é a sensação, não a aparência.

## Situação depois da 0.8.0

- **Rodada 1:** feita, menos a codificação por região (126), que o Android não deixa o app controlar bem. O toque aparece na hora aqui
  enquanto o comando viaja. A meta de 80 ms só pode ser conferida em aparelhos reais.
- **Rodada 2:** feita. Encostar dois celulares pareia de verdade, com as telas de código abertas. Numa queda curta, a
  sessão de tela inteira volta sozinha, sem nova pergunta, quando os dois lados têm esta versão.
- **Rodada 3:** feita dentro do que o Android permite: a sessão muda de aparelho, mas não a janela de outro app, e atualizar sempre
  pede um toque.
- **Rodada 4:** feita. A piscada (148) não é detectada; os outros gestos do rosto, sim.
- **Medidas:** nenhuma das metas foi conferida em aparelhos reais ainda.
