#!/usr/bin/env bash
# Instala el APK release en el emulador y ejecuta la sonda de extensiones (assets/sonda/sonda.jar):
# una extensión de prueba compilada contra las bibliotecas originales que hereda de AbstractDecoder,
# HttpSource, Interceptor, etc. Falla si alguna clase no encaja con lo que R8 dejó en el APK.
set -u
APK="$1"
adb install -r "$APK" || exit 1
adb logcat -c
adb shell am start -W -n com.mangamanhwa.app/.MainActivity --ez shiori.sonda true
for _ in $(seq 1 60); do
  if adb logcat -d -s ShioriSonda:I | grep -q "SONDA:"; then break; fi
  sleep 5
done
adb logcat -d -s ShioriSonda:I | sed 's/^.*ShioriSonda: //' > sonda.txt
cat sonda.txt
# La app tiene que seguir viva después de las pruebas de contención (2a y 2b).
if ! adb shell pidof com.mangamanhwa.app > /dev/null; then
  echo "::error title=Sonda::Shiori se cerró durante la sonda."
  adb logcat -d -b crash > cierre.txt; cat cierre.txt
  exit 1
fi
if grep -q "SONDA: OK" sonda.txt; then
  echo "::notice title=Sonda::$(grep 'SONDA:' sonda.txt)"
else
  echo "::error title=Sonda::La sonda no terminó bien (ver el registro)."
  exit 1
fi
