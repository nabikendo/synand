# Synand

Aplicativo Android para ver e controlar um aparelho pelo outro (celular, tablet e Android TV) no mesmo Wi-Fi.
O mesmo app é instalado nos dois.

As decisões do projeto e as próximas etapas estão em [docs/PROJETO.md](docs/PROJETO.md).

## Como usar

1. Baixe o APK da [última versão](https://github.com/nabikendo/synand/releases/latest), em **Assets**, e instale nos dois
   aparelhos.
2. Em um, toque em **Mostrar código**. No outro, toque em **Ler código** e aponte a câmera.
3. No aparelho que será controlado, ligue **Toques à distância** (Acessibilidade).
4. No outro, toque em **Ver e controlar** e confirme a captura na tela do aparelho espelhado.

A tela inicial é o painel **Conexões**: cada aparelho tem um cartão com foto ou última imagem da sessão, estado, bateria,
versão e latência, com **Controlar**, **Só ver** e **Touchpad**. Dá para renomear, favoritar, escolher foto, fazer o outro
aparelho tocar e enviar arquivo pelo menu do cartão. Em tablet ou paisagem aparece um painel lateral com este aparelho,
tráfego da última sessão e acessos recentes.

Durante a sessão, o painel de opções traz zoom com pinça, touchpad (toque clica, segurar arrasta, dois dedos rolam),
controle remoto para TV (D-pad, OK, volume), som do outro aparelho, teclado de quem controla, ponteiro de apresentação,
escurecer ou apagar a tela do controlado, travar a orientação, captura da tela remota, gravação, janela flutuante (PiP),
envio de arquivos, copiar e colar, inverter quem controla e bloquear e sair. Gestos de três dedos: para a esquerda volta,
para cima vai ao início, para a direita abre os recentes e para baixo as notificações.

Também tem widget de tela inicial e botão nas Configurações Rápidas para reconectar, código de **convidado** (só ver, expira
em 15 minutos, sem parear), trava do app com digital, diagnóstico de Wi-Fi e registro de acessos em **Configurações**.

### TVs

- **Android TV / Google TV:** instale o Synand na TV e pareie como qualquer aparelho. No celular aparece o modo **Controle
  remoto**; na TV, a interface aceita navegação por D-pad.
- **TV sem Android** (Samsung Tizen, LG webOS etc.): o Synand só consegue **detectar** a TV na rede e, se souber o endereço
  MAC, **acordá-la** com Wake-on-LAN. Não há como espelhar nem controlar essas TVs: elas não rodam o app nem oferecem esse
  acesso. O MAC pode ser informado no cartão da TV detectada.

### Permissões novas e por quê

- **Microfone** (`RECORD_AUDIO`): capturar o som que o outro aparelho está tocando. Alguns apps bloqueiam essa captura e
  saem mudos; nesse caso o Synand avisa. Sem a permissão, a sessão funciona sem som.
- **Biometria** (`USE_BIOMETRIC`): trava opcional do app, desligada por padrão.
- **Vibrar** (`VIBRATE`): o “fazer tocar” no outro aparelho.
- **Estado do Wi-Fi e multicast** (`ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`): diagnóstico de rede e detecção de
  TVs. Nenhum dado sai do aparelho.
- Copiar e colar entre aparelhos é **opt-in** em Configurações e só acontece quando você toca no botão. Arquivos pedem
  confirmação no destino e são salvos em `Downloads/Synand`; capturas em `Pictures/Synand` e gravações em `Movies/Synand`,
  sempre com indicador de gravação nos dois lados.
- Para digitar no outro aparelho, ative o **teclado Synand** nele (Configurações do Synand explica). Ele só escreve o que
  chega do aparelho pareado.

Quando sair versão nova, o próprio app avisa na tela inicial e atualiza por ali, depois de conferir a assinatura. Na
primeira vez, o Android pede para autorizar o Synand a instalar apps. Atualize os dois aparelhos.

### Instalar num Samsung com Android 17

- Desligue o **Bloqueador automático** durante a instalação (Configurações > Segurança e privacidade).
- No Brasil, o Android restringe apps de desenvolvedores não registrados. Sem computador, a instalação passa pelo
  [fluxo avançado](https://developer.android.com/developer-verification/guides/faq) do próprio Android, que tem uma espera
  única de 24 horas.
- Se a Acessibilidade mostrar "Configuração restrita", abra as informações do app, toque nos três pontos e escolha
  **Permitir configurações restritas**.

## Desenvolvimento

- `core`: protocolo, criptografia e gestos. Kotlin puro, testado sem Android.
- `app`: captura, vídeo, Acessibilidade e telas.

```sh
./gradlew :core:test :app:assembleDebug
```

O CI também roda os testes de `app/src/androidTest` num emulador com Android 17.

### Publicar uma versão

1. Escreva a versão nova em [release/versao.txt](release/versao.txt), no formato `MAIOR.MENOR.CORREÇÃO`.
2. Escreva o texto dela em [release/NOTAS.md](release/NOTAS.md). A primeira linha é `Synand` e o número da versão.
3. Junte na `main`. O fluxo **Release estável** roda os testes, gera o APK assinado e publica a versão com ele. Se algo
   falhar, corrija e rode o fluxo de novo em **Actions**.

O fluxo usa dois segredos do repositório (**Settings > Secrets and variables > Actions**): `KEYSTORE_BASE64`, com a chave de
assinatura em base64, e `KEYSTORE_PASSWORD`, com a senha dela. A chave tem que ser sempre a mesma, senão o Android não
instala a versão nova por cima da anterior. Guarde uma cópia fora do repositório, que é público.

Para gerar o APK assinado fora do GitHub, informe `SYNAND_KEYSTORE` (caminho do arquivo) e `SYNAND_KEYSTORE_PASSWORD` ao rodar
`:app:assembleRelease`.
