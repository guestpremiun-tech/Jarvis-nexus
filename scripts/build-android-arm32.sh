#!/usr/bin/env bash
# Compila la interfaz WebView de JARVIS NEXUS como APK universal.
# Compatible con dispositivos Android ARM32 (armeabi-v7a), incluida la Galaxy J7 Neo.
# No compila ni incluye el motor de IA local llama.cpp.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
out_dir="$repo_dir/build/android-arm32"
android_jar="$HOME/android-sdk/android.jar"
keystore="$repo_dir/jarvis-release.jks"
key_alias="jarvis"

# Permite elegir el SDK y la llave sin incrustar secretos en el proyecto.
if [ -n "$(printenv JARVIS_ANDROID_JAR 2>/dev/null || true)" ]; then
    android_jar="$(printenv JARVIS_ANDROID_JAR)"
elif [ ! -f "$android_jar" ] && [ -f "$HOME/android-sdk/platforms/android-33/android.jar" ]; then
    android_jar="$HOME/android-sdk/platforms/android-33/android.jar"
fi

if [ -n "$(printenv JARVIS_KEYSTORE 2>/dev/null || true)" ]; then
    keystore="$(printenv JARVIS_KEYSTORE)"
fi
if [ -n "$(printenv JARVIS_KEY_ALIAS 2>/dev/null || true)" ]; then
    key_alias="$(printenv JARVIS_KEY_ALIAS)"
fi

for cmd in javac d8 aapt2 zip zipalign apksigner unzip; do
    if ! command -v "$cmd" >/dev/null 2>&1; then
        printf 'Falta herramienta: %s\n' "$cmd" >&2
        exit 1
    fi
done

if [ ! -f "$android_jar" ]; then
    printf 'No encuentro android.jar de un SDK moderno: %s\n' "$android_jar" >&2
    printf 'Indicá su ruta con JARVIS_ANDROID_JAR.\n' >&2
    exit 1
fi

if [ ! -f "$keystore" ]; then
    printf 'No encuentro la clave de firma: %s\n' "$keystore" >&2
    printf 'Usá la misma llave de versiones anteriores para conservar las actualizaciones.\n' >&2
    printf 'Podés indicar su ruta mediante JARVIS_KEYSTORE.\n' >&2
    exit 1
fi

mkdir -p "$out_dir/classes" "$out_dir/dex"

printf '1/5 Compilando Java (DEX independiente de 32/64 bits)...\n'
javac -source 8 -target 8 \
    -bootclasspath "$android_jar" \
    -d "$out_dir/classes" \
    "$repo_dir/android/src/com/jarvis/nexus/MainActivity.java"

d8 --lib "$android_jar" --min-api 26 \
    --output "$out_dir/dex" \
    "$out_dir/classes/com/jarvis/nexus/MainActivity.class"

printf '2/5 Empaquetando AndroidManifest.xml y los assets web...\n'
aapt2 link \
    -o "$out_dir/resources.apk" \
    -I "$android_jar" \
    --manifest "$repo_dir/android/AndroidManifest.xml" \
    -A "$repo_dir/android/assets"

cp "$out_dir/resources.apk" "$out_dir/unsigned.apk"
zip -q -j "$out_dir/unsigned.apk" "$out_dir/dex/classes.dex"

printf '3/5 Alineando el APK...\n'
zipalign -f 4 "$out_dir/unsigned.apk" "$out_dir/aligned.apk"

printf '4/5 Firmando con tu llave (apksigner puede pedir la contraseña)...\n'
output="$out_dir/JARVIS-NEXUS-Android8plus-ARM32.apk"
apksigner sign \
    --ks "$keystore" \
    --ks-key-alias "$key_alias" \
    --out "$output" \
    "$out_dir/aligned.apk"

printf '5/5 Verificando firma y archivos obligatorios...\n'
apksigner verify --verbose "$output"
unzip -Z1 "$output" | grep -Fqx 'AndroidManifest.xml'
unzip -Z1 "$output" | grep -Fqx 'classes.dex'
unzip -Z1 "$output" | grep -Fqx 'assets/index.html'

if unzip -Z1 "$output" | grep -Eq '^lib/.*\.so$'; then
    printf 'Error: aparecieron bibliotecas nativas no previstas en la APK.\n' >&2
    exit 1
fi

printf '\nAPK lista para probar en Android 8/9 ARM32:\n%s\n' "$output"
printf 'Nota: el servidor Python/Qwen sigue siendo un componente separado.\n'
