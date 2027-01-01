# Para quem desenvolve o Synand

A versão para Windows e Linux tem detalhes próprios em [DESKTOP.md](DESKTOP.md).

## Estrutura e testes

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

1. Escreva a versão em [release/versao.txt](../release/versao.txt), no formato `MAIOR.MENOR.CORREÇÃO`.
2. Escreva as notas em [release/NOTAS.md](../release/NOTAS.md), começando com `Synand` e o número da versão.
3. Junte na `main`. O fluxo **Release estável** roda os testes, gera o APK assinado e publica a versão.

A assinatura usa os segredos `KEYSTORE_BASE64` e `KEYSTORE_PASSWORD` do repositório. A chave tem que ser sempre a mesma,
senão o Android não instala a versão nova por cima da anterior. Guarde uma cópia fora do repositório, que é público.

## Ideias para o futuro

Continuam na lista, com o número original:

- **38.** Tradução das legendas — as legendas funcionam; a tradução ainda não tem tela.
- **126.** Reenviar só a região da tela que mudou — o codificador já economiza, mas o Synand ainda não controla por região.
- **191.** MCP do Hot Reload no desktop — numa rodada futura do desktop, ligar o servidor MCP experimental do Compose Multiplatform 1.12.2 para os agentes conferirem se a tela recarregou de verdade, e avaliar as APIs v2 de janela para escolher em qual monitor ela abre.

O plano de polimento está em [PLANO-NIVEL-APPLE-HUAWEI.md](PLANO-NIVEL-APPLE-HUAWEI.md) e as decisões do
projeto em [PROJETO.md](PROJETO.md).
