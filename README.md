# Synand

Aplicativo Android para ver e controlar um aparelho pelo outro (celular e tablet) no mesmo Wi-Fi.
O mesmo app é instalado nos dois.

As decisões do projeto e as próximas etapas estão em [docs/PROJETO.md](docs/PROJETO.md).

## Como usar

1. Instale o Synand nos dois aparelhos.
2. Em um, toque em **Mostrar código**. No outro, toque em **Ler código** e aponte a câmera.
3. No aparelho que será controlado, ligue **Toques à distância** (Acessibilidade).
4. No outro, toque em **Ver e controlar** e confirme a captura na tela do aparelho espelhado.

### Instalar num Samsung com Android 17

- Desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).
- No Brasil, o Android restringe apps de desenvolvedores não registrados. Sem computador, a instalação passa pelo
  [fluxo avançado](https://developer.android.com/developer-verification/guides) do próprio Android.
- Se a Acessibilidade mostrar "Configuração restrita", abra as informações do app, toque nos três pontos e escolha
  **Permitir configurações restritas**.

## Desenvolvimento

- `core`: protocolo, criptografia e gestos. Kotlin puro, testado sem Android.
- `app`: captura, vídeo, Acessibilidade e telas.

```sh
./gradlew :core:test :app:assembleDebug
```

O CI também roda os testes de `app/src/androidTest` num emulador com Android 17.

Para que uma versão nova instale por cima da anterior, os APKs precisam da mesma chave de assinatura. Ela fica fora do
repositório: informe `SYNAND_KEYSTORE` (caminho do arquivo) e `SYNAND_KEYSTORE_PASSWORD` ao rodar `:app:assembleRelease`.
