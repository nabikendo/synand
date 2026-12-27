#!/usr/bin/env bash
# Restaura a chave de assinatura a partir dos segredos do repositório e confere se é a do Synand.
# Com outra chave, o Android não instalaria a versão nova por cima da anterior.
# Uso: signing-key.sh <arquivo de destino>
set -euo pipefail

expected=9bb8836f58236820d27a11c20aa3a312a337c746e1a479460c69ac86bd09c671

if [ -z "${KEYSTORE_BASE64:-}" ] || [ -z "${KEYSTORE_PASSWORD:-}" ]; then
  echo "::error::Cadastre os segredos KEYSTORE_BASE64 e KEYSTORE_PASSWORD em Settings > Secrets and variables > Actions."
  exit 1
fi
if ! base64 -d <<< "${KEYSTORE_BASE64//[[:space:]]/}" > "$1"; then
  echo "::error::KEYSTORE_BASE64 está incompleto ou não é o texto da chave."
  exit 1
fi
if ! details=$(keytool -list -v -keystore "$1" -alias synand -storepass:env KEYSTORE_PASSWORD 2> /dev/null); then
  echo "::error::A chave não abriu. Confira KEYSTORE_BASE64 e KEYSTORE_PASSWORD."
  exit 1
fi
actual=$(sed -n 's/^.*SHA256: *//p' <<< "$details" | head -1 | tr -d ':' | tr 'A-F' 'a-f')
if [ "$actual" != "$expected" ]; then
  echo "::error::Esta não é a chave de assinatura do Synand."
  exit 1
fi
echo "Chave de assinatura conferida."
