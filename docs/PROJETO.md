# Decisões do projeto

## O que foi definido

| Assunto | Decisão |
| --- | --- |
| Aparelhos | Celular e tablet Samsung, os dois com Android 17 |
| Uso | Pessoal, instalado por APK, sem computador |
| Rede | Mesmo Wi-Fi |
| Função | Ver e controlar, nos dois sentidos, um sentido por vez |
| Confirmação | A pergunta do Android aparece a cada sessão |
| Pareamento | QR Code uma vez, depois automático |
| Som | Vai junto, com escolha de onde sai |
| Digitação | Teclado de quem controla ou o da imagem |
| Tela do aparelho espelhado | Brilho normal ou reduzido, à escolha |
| Jogos | Simples agora; de ação no modo avançado |
| S Pen | Com pressão, no modo avançado |
| Extras | Copiar e colar, enviar arquivos, foto e gravação da tela |

## Etapas

1. **Ver e controlar**: pareamento, vídeo, toque com vários dedos, botões do sistema, brilho reduzido.
2. **Som, digitação e inverter**: som com escolha da saída, teclado local e botão para trocar quem controla.
3. **Extras**: copiar e colar, arquivos, foto e gravação.
4. **Modo avançado**: depuração sem fio para jogos de ação e pressão da S Pen. Depende de confirmação nos aparelhos.

## Como funciona

- **Conexão:** TLS 1.3 com certificado dos dois lados. Cada aparelho cria a própria chave, e o QR Code leva a impressão
  digital dela e uma senha de uso único que expira em 5 minutos. Depois disso, só aparelhos pareados conectam.
- **Vídeo:** captura do Android em H.264, até 60 quadros por segundo, no tamanho da tela de quem assiste. Quando o Wi-Fi
  não acompanha, o app descarta quadros e reduz a qualidade em vez de acumular atraso.
- **Toque:** serviço de Acessibilidade que só faz gestos. Ele não lê o conteúdo da tela e só aceita toques durante uma
  sessão confirmada.

## Limites do Android

- Apps protegidos, como os de banco e de filmes, aparecem com a tela preta.
- Bloquear o aparelho espelhado encerra a captura.
- Um toque de verdade na tela espelhada interrompe o gesto feito à distância.
- O app usa API alvo 36. Ao passar para a 37, será preciso pedir a permissão `ACCESS_LOCAL_NETWORK`.
