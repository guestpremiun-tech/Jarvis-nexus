# JARVIS NEXUS — una APK para Android ARM32 y ARM64

Esta rama parte de **`feature/android-open-apps`**, nuestra versión Android reciente con apertura de aplicaciones, alarmas, voz, servicio en segundo plano, puente JavaScript/Java y código JNI.

La APK universal conserva estas funciones y está preparada para:

- **Android mínimo:** 8.0 (API 26).
- **ARM de 32 bits:** `armeabi-v7a` (ejemplo: Samsung J7 Neo con Android 9 de 32 bits).
- **ARM de 64 bits:** `arm64-v8a` (teléfono principal).
- **Interfaz y Java:** una sola copia, porque son independientes de la arquitectura.
- **Qwen nativo:** requiere un juego completo de bibliotecas `.so` para **cada** ABI si queremos incluir IA local en ambos.

## Modo ligero predeterminado (instalable en ambas arquitecturas)

La primera compilación incluye la interfaz actual, el puente Android, apertura de aplicaciones y demás funciones Java, pero **no incluye** el motor JNI de Qwen. El código ya comprueba si falta `libjarvis_llama.so` y permite abrir la aplicación sin ella.

El modelo de unos 380 MB permanece fuera de la APK, lo cual reduce mucho más el tamaño que comprimir solo código fuente.

El script comprime DEX y assets, y mantiene intacta tu copia principal de JARVIS.

## Compilar desde Termux sin tocar la rama actual

Si todavía no descargaste la rama de prueba:

```bash
cd ~/JARVIS
git fetch origin feature/android-arm32-from-open-apps
git worktree add --detach "$HOME/JARVIS-ARM32" FETCH_HEAD
cd ~/JARVIS-ARM32
```

Este procedimiento no toca tu rama `feature/android-open-apps` ni los archivos locales sin seguimiento de `tools/`.

Compilá reutilizando el R8/D8 y el keystore que ya tenés en la carpeta principal:

```bash
JARVIS_R8_JAR="$HOME/JARVIS/tools/r8.jar" \
JARVIS_KEYSTORE="$HOME/JARVIS/build/jarvis-debug.keystore" \
bash scripts/build-android-universal.sh
```

La clave de firma se solicita interactivamente. El APK de prueba se guarda en:

```text
~/JARVIS-ARM32/build/JARVIS-NEXUS-UNIVERSAL-ARM32-ARM64.apk
```

El script valida la firma y comprueba que se incluyeron el manifest, las clases DEX y la interfaz.

## Modo con IA local para ARM32 y ARM64 (pendiente del NDK)

Primero deben existir las bibliotecas nativas de cada ABI, compiladas correctamente con el Android NDK y la misma versión compatible de llama.cpp:

```text
build/android-libs/
  armeabi-v7a/
    libjarvis_llama.so
    libllama.so
    libggml.so
    libggml-base.so
    libggml-cpu.so
    libc++_shared.so
  arm64-v8a/
    libjarvis_llama.so
    libllama.so
    libggml.so
    libggml-base.so
    libggml-cpu.so
    libc++_shared.so
```

La existencia de estas bibliotecas no garantiza por sí sola que el motor funcione: hay que probar la carga JNI, la inferencia y el consumo de RAM en ambos dispositivos.

Cuando estén todas, ejecutá:

```bash
JARVIS_WITH_NATIVE=1 \
JARVIS_R8_JAR="$HOME/JARVIS/tools/r8.jar" \
JARVIS_KEYSTORE="$HOME/JARVIS/build/jarvis-debug.keystore" \
bash scripts/build-android-universal.sh
```

El script **rechaza** los paquetes que contienen bibliotecas de solo una arquitectura para evitar una APK que no pueda instalarse en el otro teléfono. Si `llvm-strip` está disponible, elimina símbolos de depuración de las copias de bibliotecas sin alterar los originales.

Por defecto, Qwen GGUF no va dentro del APK. Una vez que ambas arquitecturas funcionen, es posible integrar el modelo de forma opcional con `JARVIS_INCLUDE_MODEL=1`; esto aumenta considerablemente el tamaño y el uso de almacenamiento.

## Lo que no debe confundirse

- **Compatible con ARM32/ARM64:** la app puede instalarse en ambos dispositivos.
- **IA offline en los dos:** requiere los dos motores nativos compilados y probados; aún no está lista.
- **Reducir el APK:** comprimir DEX/assets, quitar símbolos de depuración y dejar GGUF fuera ayuda. No aplicamos ofuscación/minificación agresiva sin reglas, porque podría romper `@JavascriptInterface`, JNI y los comandos Android.
- **Pruebas:** falta ejecutar el script en el Termux del usuario y validar la APK en el J7 Neo y en el teléfono principal.

No subas a GitHub keystores, `.env`, tokens, contraseñas, modelos sin revisar licencias ni bibliotecas privadas.
