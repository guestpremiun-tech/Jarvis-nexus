#!/usr/bin/env bash
# JARVIS NEXUS - una APK para Android ARM32 (armeabi-v7a) y ARM64 (arm64-v8a).
# Modo predeterminado: interfaz y acciones Android universales, sin JNI.
# JARVIS_WITH_NATIVE=1 exige bibliotecas de AMBAS arquitecturas.
# Los GGUF no se incluyen a menos que el usuario lo pida expresamente.
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="$PWD"
BUILD="$ROOT/build"
SDK="$(printenv JARVIS_ANDROID_JAR 2>/dev/null || true)"
JAVA_API="$PREFIX/share/java/android.jar"
R8_JAR="$ROOT/tools/r8.jar"
KEY="$BUILD/jarvis-debug.keystore"
LIB_ROOT="$BUILD/android-libs"
MODEL="$ROOT/models/jarvis-qwen-0.5b-q4.gguf"
OUT="$BUILD/JARVIS-NEXUS-UNIVERSAL-ARM32-ARM64.apk"
WITH_NATIVE="$(printenv JARVIS_WITH_NATIVE 2>/dev/null || true)"
INCLUDE_MODEL="$(printenv JARVIS_INCLUDE_MODEL 2>/dev/null || true)"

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
if [ -n "$(printenv JARVIS_NATIVE_LIB_ROOT 2>/dev/null || true)" ]; then
    LIB_ROOT="$(printenv JARVIS_NATIVE_LIB_ROOT)"
fi

for cmd in aapt2 javac java jar zip zipalign apksigner unzip mktemp; do
    command -v "$cmd" >/dev/null 2>&1 || {
        echo "Falta la herramienta: $cmd" >&2
        exit 1
    }
done
for f in "$SDK" "$JAVA_API" "$R8_JAR" "$KEY" \
    android/AndroidManifest.xml android/assets/index.html; do
    test -s "$f" || { echo "Falta archivo necesario: $f" >&2; exit 1; }
done

if [ "$INCLUDE_MODEL" = "1" ] && [ "$WITH_NATIVE" != "1" ]; then
    echo "No se incluye GGUF sin motor JNI: usa JARVIS_WITH_NATIVE=1." >&2
    exit 1
fi

# Nunca mezclar bibliotecas de ABI única en una APK declarada universal.
if [ "$WITH_NATIVE" = "1" ]; then
    for abi in armeabi-v7a arm64-v8a; do
        lib_dir="$LIB_ROOT/$abi"
        for lib in libjarvis_llama.so libllama.so libggml.so \
            libggml-base.so libggml-cpu.so libc++_shared.so; do
            test -s "$lib_dir/$lib" || {
                echo "Falta $abi/$lib. No se genera una APK con una sola ABI." >&2
                exit 1
            }
        done
    done
fi

mkdir -p "$BUILD"
STAGE="$(mktemp -d "$BUILD/universal-stage.XXXXXXXX")"
mkdir -p "$STAGE/classes" "$STAGE/dex" "$STAGE/assets"

echo "[1/6] Compilando todas las clases Java y manteniendo las funciones Android..."
find android/src -name '*.java' -print > "$STAGE/sources.txt"
test -s "$STAGE/sources.txt" || { echo "No hay fuentes Java" >&2; exit 1; }
javac -g:none -source 8 -target 8 -bootclasspath "$JAVA_API" \
    -d "$STAGE/classes" @"$STAGE/sources.txt"
(cd "$STAGE/classes" && jar cf "$STAGE/classes.jar" .)

echo "[2/6] Generando DEX universal con R8/D8..."
java -Xmx512m -cp "$R8_JAR" com.android.tools.r8.D8 \
    --lib "$SDK" --min-api 26 --output "$STAGE/dex" "$STAGE/classes.jar"
test -s "$STAGE/dex/classes.dex"

echo "[3/6] Empaquetando la interfaz (assets comprimidos)..."
cp -R android/assets/. "$STAGE/assets/"
if [ "$INCLUDE_MODEL" = "1" ]; then
    test -s "$MODEL" || { echo "No se encontro el modelo $MODEL" >&2; exit 1; }
    test "$(head -c 4 "$MODEL")" = "GGUF" || {
        echo "El modelo no tiene cabecera GGUF." >&2
        exit 1
    }
    cp "$MODEL" "$STAGE/assets/jarvis-qwen.gguf"
    echo "GGUF integrado (aumentara considerablemente el tamano del APK)."
fi

aapt2 link -o "$STAGE/resources.apk" \
    --manifest android/AndroidManifest.xml -I "$SDK" -A "$STAGE/assets"
cp "$STAGE/resources.apk" "$STAGE/unsigned.apk"
# DEX comprimido para reducir tamano; Android lo extrae al instalar.
(cd "$STAGE/dex" && zip -q -9 -u "$STAGE/unsigned.apk" classes.dex)

echo "[4/6] Configurando soporte ARM32 + ARM64..."
if [ "$WITH_NATIVE" = "1" ]; then
    for abi in armeabi-v7a arm64-v8a; do
        mkdir -p "$STAGE/lib/$abi"
        cp "$LIB_ROOT/$abi"/*.so "$STAGE/lib/$abi/"
    done
    # Comprimir el tamano de las bibliotecas quitando solo simbolos de depuracion.
    # Las copias originales dentro de build/android-libs permanecen intactas.
    if command -v llvm-strip >/dev/null 2>&1; then
        for native_lib in "$STAGE"/lib/armeabi-v7a/*.so "$STAGE"/lib/arm64-v8a/*.so; do
            llvm-strip --strip-debug "$native_lib"
        done
        echo "Bibliotecas optimizadas eliminando simbolos de depuracion."
    fi
    # El cargador nativo requiere .so sin comprimir y con alineacion correcta.
    (cd "$STAGE" && zip -q -0 -u "$STAGE/unsigned.apk" \
        lib/armeabi-v7a/*.so lib/arm64-v8a/*.so)
    echo "Incluidos los dos motores JNI; probar Qwen en cada arquitectura."
else
    echo "Vista universal ligera: no se incluye JNI ni Qwen local."
fi

echo "[5/6] Alineando y firmando con la llave existente..."
zipalign -f -p 4 "$STAGE/unsigned.apk" "$STAGE/aligned.apk"
apksigner sign --ks "$KEY" --ks-key-alias jarvis \
    --out "$OUT" "$STAGE/aligned.apk"

echo "[6/6] Verificando el paquete..."
apksigner verify --verbose "$OUT"
unzip -Z1 "$OUT" | grep -Fqx AndroidManifest.xml
unzip -Z1 "$OUT" | grep -Fqx classes.dex
unzip -Z1 "$OUT" | grep -Fqx assets/index.html

if [ "$WITH_NATIVE" = "1" ]; then
    for abi in armeabi-v7a arm64-v8a; do
        unzip -Z1 "$OUT" | grep -Fqx "lib/$abi/libjarvis_llama.so"
    done
elif unzip -Z1 "$OUT" | grep -Eq '^lib/'; then
    echo "El paquete ligero tiene bibliotecas nativas inesperadas." >&2
    exit 1
fi

echo ""
echo "APK universal preparada: $OUT"
echo "El codigo Java y el WebView sirven para ARM32 y ARM64."
echo "Modo JNI activado: $WITH_NATIVE"
echo "Intermedios conservados en: $STAGE"

