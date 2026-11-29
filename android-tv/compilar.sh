#!/usr/bin/env sh
# Compila o APK do Painel TV.  Uso:  ./compilar.sh [https://endereco-do-servidor]
# Precisa do Android SDK (ANDROID_HOME) e, para assinar com a sua chave, do arquivo assinatura/assinatura.properties.
cd "$(dirname "$0")" || exit 1
EXTRA=""
[ -n "$1" ] && EXTRA="-PservidorUrl=$1"
if [ -f assinatura/assinatura.properties ]; then
  ASSIN=$(sed -e '/^\s*$/d' -e 's/^/-P/' assinatura/assinatura.properties | tr '\n' ' ')
else
  echo "AVISO: assinatura/assinatura.properties não encontrado: o APK sai com assinatura de teste (não atualiza instalações antigas)."
fi
./gradlew assembleRelease $ASSIN $EXTRA || exit 1
cp app/build/outputs/apk/release/app-release.apk ../public/downloads/painel-tv.apk
node -e "const i=require('../apk-info').apkInfo('../public/downloads/painel-tv.apk');console.log('Versão '+i.versionName+' (código '+i.versionCode+'), '+Math.round(i.tamanho/1024)+' KB')" 2>/dev/null
echo "Pronto: public/downloads/painel-tv.apk"
echo "Para atualizar as TVs de todos os clientes: publique este arquivo no servidor de licenças (\"App Android das TVs\")."
echo "Lembrete: a cada nova versão, aumente versionCode e versionName em app/build.gradle."
