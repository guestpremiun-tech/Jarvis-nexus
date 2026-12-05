# Auditoría técnica — JARVIS NEXUS (5 de diciembre de 2026)

## Alcance

Se revisó la rama Android más reciente: `feature/android-native-tts-birthday`, que incluye las funciones de `feature/android-arm32-from-open-apps`. No se modificaron `main` ni la rama de trabajo del teléfono. Esta propuesta se conserva en `fix/auditoria-android-universal-20261205` hasta que el desarrollador pruebe y apruebe la integración.

Se examinaron las clases Java, AndroidManifest, WebView/JavaScript, JNI C++, scripts de empaquetado y firma, servidor Python, motor llama-server y documentación.

## Problemas corregidos

| Área | Cambio |
| --- | --- |
| Importar Qwen GGUF | Límite de 1 GiB; no se borra el modelo anterior antes de reemplazarlo; validación de tamaño y cabecera. |
| Modelo integrado | Copia controlada desde assets, con límites; valida el GGUF privado antes de reutilizarlo. |
| JNI Unicode | Convierte correctamente UTF-16 de Java a UTF-8; evita pasar bytes UTF-8 arbitrarios a `NewStringUTF`. |
| JNI generación | Ajusta la longitud de respuesta al contexto; expande buffer de tokens largos; bloquea marcadores ChatML en texto del usuario; reduce hilos a dos. |
| Servicio de voz | Reconoce `Jarvis` como palabra completa; elige el español disponible cuando es posible. |
| APK universal | Firma y verifica un archivo temporal antes de reemplazar la APK final; verifica entradas ZIP sin tuberías susceptibles a SIGPIPE; limpia temporales salvo `JARVIS_KEEP_STAGE=1`. |
| Firma ARM64 antigua | Elimina la contraseña escrita directamente en `build-jarvis.sh`; se solicita interactivamente. |
| AndroidManifest | Incrementa `versionCode` para poder instalar una actualización y desactiva HTTP sin cifrar en la APK. |
| Interfaz | Diferencia correctamente APK ligera sin motor JNI de APK con Qwen; muestra estado de TextToSpeech en diagnósticos. |
| Motor web opcional | Acota historial y tamaño de respuesta según el pequeño contexto local; detiene el servidor Qwen iniciado por el proceso al salir y rota logs mayores de 2 MiB. |
| Calidad | `scripts/check-project.py` y GitHub Actions comprueban sintaxis Python, JavaScript, Bash, manifest, puente Java/JS y compilación Java; el flujo también intenta empaquetar una APK ligera con clave temporal. |

## Qué permanece pendiente

- El código JNI requiere recompilación con **la misma versión compatible de llama.cpp** que use la aplicación. El script Termux no recompila C++ por sí solo.
- No se ha ejecutado una prueba real de voz, alarmas, reconocimiento, Qwen y navegación en Android 9 ARM32 ni Android 15 ARM64 con esta nueva revisión.
- Para Qwen nativo en una APK universal faltan bibliotecas `lib/armeabi-v7a` y `lib/arm64-v8a` construidas con NDK. La APK ligera conserva la interfaz y los controles Android, pero no infiere texto.
- La síntesis de voz offline depende del motor TTS y voces de español instaladas en el teléfono.
- Falta la licencia del código original y la auditoría de licencias de llama.cpp/Qwen antes de liberar el repositorio.
- Una comprobación estática o una APK firmada **no garantizan** ausencia de fallos en ejecución.

## Validar en Termux antes de reemplazar la app

Si usás el worktree `~/JARVIS-UNIVERSAL`:

```bash
cd ~/JARVIS-UNIVERSAL || exit
git status --short
git fetch origin fix/auditoria-android-universal-20261205
git merge --ff-only FETCH_HEAD
python scripts/check-project.py

JARVIS_R8_JAR="$HOME/JARVIS/tools/r8.jar" \
JARVIS_KEYSTORE="$HOME/JARVIS/build/jarvis-debug.keystore" \
bash scripts/build-android-universal.sh
```

El script solicita la contraseña de firma en la terminal, sin guardarla en GitHub. Si hay cambios locales que impiden `git merge --ff-only`, preservalos en lugar de usar `git reset --hard`. Conservá tu APK anterior como respaldo, instalá la actualización con la misma firma y probá funciones reales antes de distribuirla.

El resultado de modo ligero es `build/JARVIS-NEXUS-UNIVERSAL-ARM32-ARM64.apk`.

Para un diagnóstico de falla del empaquetado, `JARVIS_KEEP_STAGE=1` conserva sus temporales.

## Verificación independiente

El flujo de GitHub Actions compila el Java contra el SDK de Android y puede producir una APK ligera usando una **clave efímera** exclusiva del runner. Esa clave **no** sustituye tu keystore ni sirve para actualizar una versión instalada de JARVIS.

Pruebas de ejecución en un teléfono siguen siendo necesarias.
