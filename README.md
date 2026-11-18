# JARVIS NEXUS

Asistente Android experimental con interfaz HTML/CSS/JavaScript, integración Java (WebView y funciones del teléfono) y motor de IA local C++/llama.cpp mediante JNI. El modelo GGUF se importa por separado.

> **Estado: en desarrollo.** La APK abre en Android, pero la integración del motor local y el flujo de importación de modelos aún necesitan pruebas. La compilación automática también está en depuración (D8).

## Empieza aquí

**[Guía completa para principiantes: aprender, compilar en Termux o PC y personalizar JARVIS](docs/GUIA-DE-COMPILACION.md)**

### Tecnologías

| Tecnología | Para qué sirve |
| --- | --- |
| HTML | Estructura de la interfaz |
| CSS | Diseño futurista |
| JavaScript | Botones, chat y comunicación con Android |
| Java | Aplicación Android, WebView, selector de archivos, voz |
| C++ / JNI | Conecta Java con llama.cpp |
| llama.cpp | Ejecuta modelos GGUF localmente |
| Python | Servidor opcional para el modo Termux/web |

### Compilación rápida (Termux, con entorno ya preparado)

```bash
cd ~/JARVIS
git checkout feature/android-open-apps
bash build-jarvis.sh
```

El script **no descarga ni compila automáticamente** llama.cpp: requiere bibliotecas ARM64 ya preparadas en `build/android-libs/arm64-v8a/`, SDK, herramientas Android y un keystore local. Consulta la guía para preparar todo.

### Personalización

Edita `android/assets/index.html` para la interfaz, `android/src/com/jarvis/nexus/` para Android y `android/native/jarvis_llama.cpp` para la integración de IA.

### Seguridad y licencias

No publiques `.env`, tokens, contraseñas, claves privadas, keystores ni modelos sin verificar sus licencias. **Este repositorio todavía no incluye una licencia de código abierto explícita**: antes de anunciarlo como open source hay que elegir y agregar un archivo `LICENSE` y revisar las licencias de las dependencias.

Contribuciones y mejoras son bienvenidas cuando el proyecto esté listo para colaboración.
