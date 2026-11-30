# JARVIS NEXUS — APK compatible con Android ARM32

Esta variante empaqueta la interfaz Android de **JARVIS NEXUS** en una APK que puede instalarse tanto en dispositivos ARM de 32 bits (`armeabi-v7a`) como en ARM64. La aplicación está hecha en **Java + WebView**, sin bibliotecas nativas (`.so`), así que el mismo archivo APK sirve para ambas arquitecturas; no hace falta forzar una ABI ni incluir binarios ARM64.

- **Android mínimo:** 8.0 (API 26).
- **Dispositivo objetivo inicial:** Samsung J7 Neo, Android 9 de 32 bits (API 28).
- **Interfaz:** `android/assets/index.html`.
- **Motor de IA:** sigue siendo un componente **separado**. Esta APK no incluye Python, `llama.cpp` ni el archivo GGUF.
- **Servidor esperado por la interfaz:** `http://127.0.0.1:8000` **en el mismo dispositivo**. Si no está funcionando, la interfaz mostrará que el servidor no está conectado.

## Compilar desde Termux (teléfono principal)

Necesitás `javac` (JDK), `d8`, `aapt2`, `zip`, `unzip`, `zipalign`, `apksigner`, un `android.jar` moderno (SDK 33 recomendado) y la **misma llave de firma** que se utilizó en las APK anteriores.

En la copia del proyecto que incluye esta rama:

```bash
cd ~/JARVIS
bash scripts/build-android-arm32.sh
```

El script localiza por defecto `~/android-sdk/android.jar` y `~/JARVIS/jarvis-release.jks`. Si los tenés en otro lugar, indicá la ruta sin publicar los archivos ni las contraseñas:

```bash
JARVIS_ANDROID_JAR="/ruta/al/android.jar" \
JARVIS_KEYSTORE="/ruta/a/jarvis-release.jks" \
bash scripts/build-android-arm32.sh
```

La salida firmada se guarda en:

```text
build/android-arm32/JARVIS-NEXUS-Android8plus-ARM32.apk
```

El script comprueba la firma con `apksigner verify` y verifica que el APK contenga `classes.dex`, `AndroidManifest.xml` y `assets/index.html`. No borra modelos, códigos ni llaves de firma.

## Qué queda por hacer para una IA 100 % local en el J7 Neo

El `llama-server` compilado anteriormente en el teléfono principal es **ARM64**, por lo que **no funcionará directamente en Android ARM32**. Para que JARVIS responda sin Internet en el J7 Neo hará falta compilar un motor compatible con ARM32, comprobar memoria y rendimiento con un modelo suficientemente pequeño, y conectar ese motor al WebView. Esa fase **no está incluida** en esta primera APK de compatibilidad.

> El proyecto se prepara para Android 8/9 y ARM32, pero hasta probar el archivo en un J7 Neo real no podemos garantizar que todas las funciones web —sobre todo el reconocimiento de voz— funcionen en su versión de Android System WebView.
