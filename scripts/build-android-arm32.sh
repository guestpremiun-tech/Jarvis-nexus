#!/usr/bin/env bash
# JARVIS NEXUS: compilacion de prueba para Android 8/9 ARM32.
# Mantiene todas las clases Java y la interfaz de feature/android-open-apps.
# Sin bibliotecas armeabi-v7a, compila la interfaz y las acciones Android,
# pero el motor Qwen JNI permanecera desactivado.
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="$PWD"
BUILD="$ROOT/build"
SDK="$(printenv JARVIS_ANDROID_JAR 2>/dev/null || true)"
JAVA_API="${JARVIS_JAVA_API:-${PREFIX:-/no-termux-prefix}/share/java/android.jar}"
R8_JAR="$ROOT/tools/r8.jar"
KEY="$BUILD/jarvis-debug.keystore"
LIBS="$BUILD/android-libs/armeabi-v7a"
MODEL="$ROOT/models/jarvis-qwen-0.5b-q4.gguf"
OUT="$BUILD/JARVIS-NEXUS-ARM32-PREVIEW.apk"

if [ -z "$SDK" ]; then SDK="$HOME/android-sdk/android.jar"; fi
if [ -n "$(printenv JARVIS_JAVA_API 2>/dev/null || true)" ]; then
  JAVA_API="$(printenv JARVIS_JAVA_API)"
fi
if [ -n "$(printenv JARVIS_R8_JAR 2>/dev/null || true)" ]; then
  R8_JAR="$(printenv JARVIS_R8_JAR)"
fi
if [ -n "$(printenv JARVIS_KEYSTORE 2>/dev/null || true)" ]; then
  KEY="$(printenv JARVIS_KEYSTORE)"
fi
if [ -n "$(printenv JARVIS_ARM32_LIB_DIR 2>/dev/null || true)" ]; then
  LIBS="$(printenv JARVIS_ARM32_LIB_DIR)"
fi

for cmd in aapt2 javac java jar zip zipalign apksigner unzip mktemp; do
  command -v "$cmd" >/dev/null 2>&1 || {
    echo "Falta la herramienta: $cmd" >&2
    exit 1
  }
done
for file in "$SDK" "$JAVA_API" "$R8_JAR" "$KEY" \
  android/AndroidManifest.xml android/assets/index.html; do
  test -s "$file" || { echo "Falta archivo requerido: $file" >&2; exit 1; }
done

mkdir -p "$BUILD"
STAGE="$(mktemp -d "$BUILD/arm32-stage.XXXXXXXX")"
mkdir -p "$STAGE/classes" "$STAGE/dex" "$STAGE/assets"

echo "[1/6] Compilando todas las clases Java de la rama actual..."
find android/src -name '*.java' -print > "$STAGE/java-sources.txt"
test -s "$STAGE/java-sources.txt" || { echo "No hay fuentes Java" >&2; exit 1; }
javac -g:none -source 8 -target 8 -bootclasspath "$JAVA_API" \
  -d "$STAGE/classes" @"$STAGE/java-sources.txt"
(cd "$STAGE/classes" && jar cf "$STAGE/java-classes.jar" .)

echo "[2/6] Generando DEX con el R8/D8 compatible de tu Termux..."
java -Xmx512m -cp "$R8_JAR" com.android.tools.r8.D8 \
  --lib "$SDK" --min-api 26 --output "$STAGE/dex" "$STAGE/java-classes.jar"
test -s "$STAGE/dex/classes.dex"

echo "[3/6] Empaquetando interfaz Android..."
cp -R android/assets/. "$STAGE/assets/"
if [ "$(printenv JARVIS_INCLUDE_MODEL 2>/dev/null || true)" = "1" ]; then
  test -s "$MODEL" || { echo "Falta modelo GGUF: $MODEL" >&2; exit 1; }
  test "$(head -c 4 "$MODEL")" = "GGUF" || {
    echo "Archivo de modelo no es GGUF" >&2
    exit 1
  }
  cp "$MODEL" "$STAGE/assets/jarvis-qwen.gguf"
  echo "Modelo agregado a la APK; comproba memoria libre en el dispositivo."
fi

aapt2 link -o "$STAGE/resources.apk" \
  --manifest android/AndroidManifest.xml -I "$SDK" -A "$STAGE/assets"
cp "$STAGE/resources.apk" "$STAGE/unsigned.apk"
(cd "$STAGE/dex" && zip -q -0 -u "$STAGE/unsigned.apk" classes.dex)

echo "[4/6] Verificando bibliotecas nativas..."
if [ -d "$LIBS" ]; then
  test -s "$LIBS/libjarvis_llama.so" || {
    echo "Falta libjarvis_llama.so de 32 bits en $LIBS" >&2
    exit 1
  }
  mkdir -p "$STAGE/lib/armeabi-v7a"
  cp "$LIBS"/*.so "$STAGE/lib/armeabi-v7a/"
  (cd "$STAGE" && zip -q -0 -u "$STAGE/unsigned.apk" lib/armeabi-v7a/*.so)
  echo "Motor ARM32 agregado; requiere validacion real de llama.cpp en J7 Neo."
else
  echo "Sin bibliotecas ARM32: compila interfaz y controles; Qwen JNI no funcionara."
fi

echo "[5/6] Alineando y firmando con la llave existente..."
zipalign -f -p 4 "$STAGE/unsigned.apk" "$STAGE/aligned.apk"
# apksigner solicita la contrasena; no se guarda ni se publica en el codigo.
apksigner sign --ks "$KEY" --ks-key-alias jarvis \
  --out "$OUT" "$STAGE/aligned.apk"

echo "[6/6] Verificando el APK resultante..."
apksigner verify --verbose "$OUT"
unzip -Z1 "$OUT" | grep -Fqx AndroidManifest.xml
unzip -Z1 "$OUT" | grep -Fqx classes.dex
unzip -Z1 "$OUT" | grep -Fqx assets/index.html
if unzip -Z1 "$OUT" | grep -Eq '^lib/arm64-v8a/'; then
  echo "Error: se empaquetaron bibliotecas ARM64 en la APK ARM32." >&2
  exit 1
fi

echo "APK generada: $OUT"
echo "Importante: si no incluiste lib/armeabi-v7a, el chat Qwen nativo estara desactivado."
echo "Los archivos intermedios quedaron en: $STAGE"

