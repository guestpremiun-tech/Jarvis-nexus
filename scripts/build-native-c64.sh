#!/usr/bin/env bash
# JARVIS NEXUS / arm64: reactor visual C puro + chat JNI existente.
# Ejecutar en Termux ARM64. Conserva build/android-libs y tu clave de firma.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
if [ "$(uname -m)" != "aarch64" ]; then
  echo "Este script compila en Termux ARM64 (aarch64)." >&2
  exit 1
fi
command -v clang >/dev/null || { echo "Instala clang: pkg install clang" >&2; exit 1; }
command -v javac >/dev/null || { echo "Instala openjdk-21" >&2; exit 1; }
JAVA_ROOT="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
JNI="$JAVA_ROOT/include"
if [ ! -f "$JNI/jni.h" ]; then
  echo "No se encuentra jni.h. Configura JAVA_HOME a tu OpenJDK de Termux." >&2
  exit 1
fi
DEST="$ROOT/build/android-libs/arm64-v8a"
mkdir -p "$DEST"
echo "[1/3] Compilando reactor gráfico C para ARM64..."
clang -std=c11 -O2 -fPIC -shared \
  -I "$JNI" \
  -I "$JNI/linux" \
  -Wl,-soname,libjarvis_visual.so \
  -o "$DEST/libjarvis_visual.so" \
  "$ROOT/android/native/jarvis_visual.c" -lm
test -s "$DEST/libjarvis_visual.so" || { echo "Fallo compilacion C"; exit 1; }
echo "[2/3] Compilando APK ARM64 y preservando Qwen JNI..."
bash "$ROOT/build-jarvis.sh"
test -s "$ROOT/build/JARVIS-NEXUS-NATIVE.apk"
unzip -Z1 "$ROOT/build/JARVIS-NEXUS-NATIVE.apk" | grep -Fxq "lib/arm64-v8a/libjarvis_visual.so" || {
 echo "La APK no contiene el reactor C." >&2
 exit 1
}
echo "[3/3] APK ARM64 terminada con reactor nativo C:"
ls -lh "$ROOT/build/JARVIS-NEXUS-NATIVE.apk"
echo 'Copiar con: cp build/JARVIS-NEXUS-NATIVE.apk ~/storage/downloads/'
