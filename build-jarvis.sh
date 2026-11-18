#!/data/data/com.termux/files/usr/bin/bash
# JARVIS NEXUS - APK Android ARM64 con motor local precompilado
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"
OUT="$ROOT/build"
SDK="$HOME/android-sdk/android.jar"
JAVA_API="$PREFIX/share/java/android.jar"
LIBS="$OUT/android-libs/arm64-v8a"
KEY="$OUT/jarvis-debug.keystore"
APK="$OUT/JARVIS-NEXUS-NATIVE.apk"

for tool in aapt2 javac java jar zip zipalign apksigner unzip; do
  command -v "$tool" >/dev/null || { echo "Falta herramienta: $tool"; exit 1; }
done
for f in "$SDK" "$JAVA_API" android/AndroidManifest.xml android/assets/index.html; do
  test -f "$f" || { echo "Falta archivo: $f"; exit 1; }
done
test -f "$KEY" || { echo "Falta keystore: $KEY"; exit 1; }
test -f "$ROOT/tools/r8.jar" || { echo "Falta tools/r8.jar (D8 8.6.17)"; exit 1; }
test -f "$LIBS/libjarvis_llama.so" || { echo "Falta motor JNI. Conserva build/android-libs."; exit 1; }
test -f "$LIBS/libllama.so" || { echo "Falta llama.cpp nativo."; exit 1; }
grep -q 'IMPORTAR QWEN GGUF' android/assets/index.html || { echo "La interfaz no incluye IMPORTAR QWEN GGUF"; exit 1; }
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/apk-stage/lib/arm64-v8a"
rm -rf "$OUT/classes" "$OUT/dex" "$OUT/apk-stage"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/apk-stage/lib/arm64-v8a"

echo "[1/6] Compilando Java..."
find android/src -name '*.java' -print > "$OUT/java-sources.txt"
test -s "$OUT/java-sources.txt" || { echo "No hay fuentes Java"; exit 1; }
javac -g:none -source 8 -target 8 -bootclasspath "$JAVA_API" -d "$OUT/classes" @"$OUT/java-sources.txt"

echo "[2/6] Generando DEX..."
(cd "$OUT/classes" && jar cf "$OUT/jarvis-classes.jar" .)
# Usar D8 8.6.17: la version D8 3.3.20-dev de Termux falla con MainActivity$1.class.
java -Xmx512m -cp "$ROOT/tools/r8.jar" com.android.tools.r8.D8 \
  --lib "$SDK" --min-api 26 --output "$OUT/dex" "$OUT/jarvis-classes.jar"
test -s "$OUT/dex/classes.dex"

echo "[3/6] Empaquetando interfaz actual..."
aapt2 link -o "$OUT/jarvis-base-fresh.apk" --manifest android/AndroidManifest.xml -I "$SDK" -A android/assets
cp "$OUT/jarvis-base-fresh.apk" "$OUT/jarvis-unsealed.apk"
(cd "$OUT/dex" && zip -q -0 -u "$OUT/jarvis-unsealed.apk" classes.dex)

echo "[4/6] Agregando bibliotecas nativas..."
cp "$LIBS"/*.so "$OUT/apk-stage/lib/arm64-v8a/"
(cd "$OUT/apk-stage" && zip -q -0 -u "$OUT/jarvis-unsealed.apk" lib/arm64-v8a/*.so)

echo "[5/6] Alineando y firmando..."
zipalign -f -p 4 "$OUT/jarvis-unsealed.apk" "$OUT/jarvis-aligned.apk"
apksigner sign --ks "$KEY" --ks-key-alias jarvis --ks-pass pass:android --key-pass pass:android --out "$APK" "$OUT/jarvis-aligned.apk"
apksigner verify --verbose "$APK"
unzip -p "$APK" assets/index.html | grep -q 'IMPORTAR QWEN GGUF' || { echo "Error: APK sin boton de importacion"; exit 1; }
unzip -l "$APK" | grep -q 'lib/arm64-v8a/libjarvis_llama.so' || { echo "Error: APK sin JNI"; exit 1; }

echo "[6/6] APK terminada:"
ls -lh "$APK"
echo "Para copiarla a Descargas:"
echo 'cp build/JARVIS-NEXUS-NATIVE.apk ~/storage/downloads/'
echo "Nota: la firma y el contenido se verificaron; falta probar carga JNI y Qwen en Android."
