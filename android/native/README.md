# Motor de IA integrado (trabajo en curso)

Se añadió un puente JNI entre Android y llama.cpp, con generación en un hilo separado y una ruta de respuesta en la interfaz. **No significa que la APK actual ya incluya Qwen.**

## Requisitos para una APK autónoma

1. Compilar `android/native/jarvis_llama.cpp` con Android NDK (ARM64) y una versión compatible de llama.cpp, usando `android/native/CMakeLists.txt`.
2. Empaquetar `libjarvis_llama.so` y sus dependencias en `lib/arm64-v8a/` de la APK.
3. Proporcionar legalmente el archivo GGUF Qwen y copiarlo al almacenamiento privado de la app en `files/models/jarvis-qwen.gguf` (o implementar importación desde el selector de archivos).
4. Verificar generación y consumo de memoria en un dispositivo real.

**Importante:** la compilación Termux existente con javac + D8 + aapt2 no ejecuta CMake ni incluye bibliotecas nativas o el modelo. Hasta completar esos pasos, la interfaz utiliza el servidor local anterior de Termux. No confundir «código fuente JNI añadido» con «motor compilado y probado».

El código nativo depende de la API actual de llama.cpp; fijar y probar una revisión concreta antes de producir una APK de distribución.
