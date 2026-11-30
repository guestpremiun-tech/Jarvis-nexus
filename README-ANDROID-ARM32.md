# JARVIS NEXUS: Android 8/9 ARM32 (rama actual)

La rama `feature/android-arm32-from-open-apps` se creó directamente desde **`feature/android-open-apps`** para conservar las funciones Android recientes: acciones del teléfono, alarmas, voz, servicios, puente JavaScript/Java y código JNI.

## Qué significa «compatible con ARM32»

- Android mínimo: **8.0 (API 26)**, según el manifest existente.
- Equipo objetivo inicial: **Samsung J7 Neo con Android 9 de 32 bits**.
- La interfaz HTML y las clases Java compiladas en DEX **no dependen de una ABI**.
- Para ejecutar la IA Qwen local dentro de la APK, se necesitan **bibliotecas JNI compiladas para `armeabi-v7a`**. Las bibliotecas `arm64-v8a` del otro teléfono **no sirven** en Android de 32 bits.
- La versión inicial compila e instala la interfaz y las acciones Android **sin incluir Qwen nativo**; `MainActivity` ya detecta la ausencia de `libjarvis_llama.so` sin cerrar la app.
- No se ha probado todavía el resultado en el J7 Neo real ni se ha validado el motor llama.cpp para ARM32.

## Compilación en Termux sin tocar tu rama de trabajo

Tu proyecto principal puede seguir en `feature/android-open-apps`, con su carpeta `tools/` y cualquier archivo de trabajo local. Para mantenerlo intacto, creá una **carpeta de trabajo separada**:

```bash
cd ~/JARVIS
git fetch origin feature/android-arm32-from-open-apps
git worktree add --detach "$HOME/JARVIS-ARM32" FETCH_HEAD
cd ~/JARVIS-ARM32
```

El script necesita las mismas herramientas que `build-jarvis.sh`: Java, `aapt2`, `zip`, `zipalign`, `apksigner`, `unzip`, SDK `android.jar` y **R8/D8**. Reutilizá la copia local de `tools/r8.jar` y tu llave de desarrollo sin subirlas a GitHub:

```bash
JARVIS_R8_JAR="$HOME/JARVIS/tools/r8.jar" \
JARVIS_KEYSTORE="$HOME/JARVIS/build/jarvis-debug.keystore" \
bash scripts/build-android-arm32.sh
```

El proceso solicita la contraseña del keystore y deja el resultado en:

```text
~/JARVIS-ARM32/build/JARVIS-NEXUS-ARM32-PREVIEW.apk
```

El script comprueba la firma, `classes.dex`, `assets/index.html` y que no aparezcan bibliotecas `arm64-v8a` dentro del APK. El directorio `~/JARVIS/tools/` no se modifica.

## Futuro: habilitar Qwen offline en ARM32

Una vez compilado y probado el motor JNI de 32 bits con el Android NDK y una revisión compatible de llama.cpp, ubicá sus bibliotecas (incluidas todas las dependencias `.so`) en:

```text
~/JARVIS-ARM32/build/android-libs/armeabi-v7a/
```

El script las empaquetará como `lib/armeabi-v7a/*.so`. Podés seleccionar otra carpeta mediante `JARVIS_ARM32_LIB_DIR`.

El modelo Qwen GGUF no se incluye por defecto para ahorrar almacenamiento y memoria. Si lo necesitás en la APK, una vez verificado que la generación funciona en ARM32, podés definir `JARVIS_INCLUDE_MODEL=1`. También podés importarlo desde el selector de archivos del propio JARVIS cuando haya un motor JNI funcional.

**No publiques ni compartas** los keystores, tokens, `.env` ni contraseñas. Una APK que se abre sin fallar todavía no demuestra que Qwen responde sin Internet.
