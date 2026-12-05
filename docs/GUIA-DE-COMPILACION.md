# Guía de JARVIS NEXUS: de cero a tu propia APK

Esta guía está escrita para quien está empezando. No necesitas dominar todos los lenguajes antes de explorar el proyecto.

## 1. ¿Qué estamos construyendo?

JARVIS NEXUS es una aplicación Android que muestra una interfaz web dentro de una **WebView**. JavaScript se comunica con Java mediante el puente `JarvisDevice`; Java puede invocar código nativo C++ por **JNI**, y ese código utiliza **llama.cpp** para cargar un modelo **GGUF**. También existe un servidor Python opcional para trabajar desde Termux.

```text
android/assets/index.html (HTML + CSS + JavaScript)
             |
       WebView / JarvisDevice
             |
android/src/com/jarvis/nexus/MainActivity.java
             |
            JNI
             |
android/native/jarvis_llama.cpp
             |
          llama.cpp
             |
      Modelo local .gguf
```

La APK universal ligera no incluye el modelo GGUF ni el motor nativo de Qwen. La compilación ARM64 original puede incluirlos si están disponibles, pero ocupará mucho más espacio. El motor local requiere pruebas en Android real.

## 2. Qué aprender primero

- **HTML**: elementos como `<button>`, `<input>` y `<div>`.
- **CSS**: colores, tamaños, paneles, diseño adaptable.
- **JavaScript**: eventos, funciones, mensajes y actualización de la interfaz.
- **Java**: actividades Android, permisos, WebView y selección de archivos.
- **C++ y JNI**: carga del modelo y generación local con llama.cpp.
- **Git**: descargar, actualizar y compartir código sin perder cambios.

**Ejercicio inicial:** cambia un texto de `android/assets/index.html`, recompila y comprueba el resultado en la APK.

## 3. Estructura importante del repositorio

```text
android/
  AndroidManifest.xml
  assets/index.html
  src/com/jarvis/nexus/MainActivity.java
  native/jarvis_llama.cpp
  native/CMakeLists.txt
app/index.html
core.py
server.py
build-jarvis.sh
```

`build/`, `models/`, el SDK, las claves y las bibliotecas compiladas pueden existir solo en tu máquina. No supongas que están incluidos al clonar el repositorio.

## 4. Preparar Android con Termux

Instala Termux desde una fuente confiable y configura acceso a Descargas:

```bash
termux-setup-storage
pkg update
pkg install git python openjdk-21 clang cmake ninja make zip unzip
```

Necesitarás además `aapt2`, `d8`, `zipalign`, `apksigner`, un `android.jar` del SDK y bibliotecas nativas ARM64. Los nombres de paquetes pueden variar según el repositorio de Termux.

Clona el proyecto:

```bash
git clone -b feature/android-open-apps https://github.com/guestpremiun-tech/Jarvis-nexus.git ~/JARVIS
cd ~/JARVIS
```

Si ya lo tienes:

```bash
cd ~/JARVIS
git pull --ff-only origin feature/android-open-apps
```

### Requisitos exactos del script actual

`build-jarvis.sh` busca:

- `~/android-sdk/android.jar` (SDK Android).
- `$PREFIX/share/java/android.jar` (compilación Java en Termux).
- `aapt2`, `javac`, `d8`, `jar`, `zip`, `zipalign`, `apksigner` y `unzip`.
- `build/jarvis-debug.keystore` con alias `jarvis`. La contraseña se solicita de manera interactiva; en las pruebas iniciales se utilizó una clave de desarrollo, nunca apta para publicar.
- `build/android-libs/arm64-v8a/` con `libjarvis_llama.so`, `libllama.so`, `libggml.so`, `libggml-base.so`, `libggml-cpu.so` y `libc++_shared.so`.

El script **no instala esas herramientas ni crea las bibliotecas automáticamente**. El archivo `build/` no debe borrarse si contiene las bibliotecas y el keystore que necesitas.

### Compilar cuando ya está preparado

```bash
cd ~/JARVIS
bash build-jarvis.sh
```

Salida esperada **si todos los pasos funcionan**:

```text
build/JARVIS-NEXUS-NATIVE.apk
```

Copiar e instalar:

```bash
cp build/JARVIS-NEXUS-NATIVE.apk ~/storage/downloads/
termux-open ~/storage/downloads/JARVIS-NEXUS-NATIVE.apk
```

El teléfono puede pedir autorización para instalar aplicaciones desde Termux. Instala solo APK que hayas compilado o cuya procedencia conozcas.

**Problema conocido:** algunas versiones de D8/R8 fallan con `NullPointerException` al convertir clases Java. El script se ha modificado para empaquetar las clases en un JAR y quitar información de depuración, pero esta solución todavía necesita validación. Si falla, actualiza las herramientas Android; no es necesario recompilar llama.cpp por un error de D8.

## 5. Compilar en PC: Windows, Linux o macOS

### Requisitos

1. **Git**.
2. **JDK** compatible con la versión del Android Gradle Plugin o herramientas de compilación que uses.
3. **Android Studio**, con Android SDK, SDK Build-Tools, **NDK** y **CMake** instalados desde SDK Manager.
4. Un dispositivo Android ARM64 o emulador compatible.
5. Un modelo GGUF compatible, obtenido conforme a su licencia.

Clona:

```bash
git clone -b feature/android-open-apps https://github.com/guestpremiun-tech/Jarvis-nexus.git
cd Jarvis-nexus
```

### Importante: estado del proyecto PC

**Este repositorio no incluye todavía un proyecto Android Gradle completo listo para pulsar “Build APK” en Android Studio.** El script `build-jarvis.sh` es específico de Termux, usa `$PREFIX` y rutas Android, y no funciona sin cambios en Windows/macOS/Linux.

Para compilar en PC hay que preparar un proyecto Android con Gradle/Android Gradle Plugin y configurar:

- `namespace` y `applicationId`: `com.jarvis.nexus`.
- `minSdk`: 26; `targetSdk`: según la configuración del proyecto y los requisitos actuales de Android.
- `MainActivity.java` y las otras clases Java de `android/src/`.
- `android/assets/index.html` como asset de la aplicación.
- `android/AndroidManifest.xml` (adaptándolo al proyecto Gradle).
- CMake/NDK para compilar `android/native/jarvis_llama.cpp` y una versión compatible de llama.cpp para `arm64-v8a`.
- Empaquetar las bibliotecas `.so` nativas correctas y la biblioteca C++ necesaria.
- Firma de desarrollo y prueba de importación GGUF.

El archivo `android/native/CMakeLists.txt` **espera encontrar el código fuente compatible de llama.cpp en `android/native/llama.cpp/`**. No basta con abrir el repositorio en Android Studio: hay que añadir ese código fuente y completar la integración Gradle. Tampoco conviene copiar sin verificar bibliotecas generadas por Termux como si fueran compilaciones oficiales NDK.

### Cómo sería el flujo final en PC

Cuando exista el proyecto Gradle configurado, la compilación se hará desde Android Studio o mediante `gradlew assembleDebug` (en Windows, `gradlew.bat assembleDebug`). **Este comando es el objetivo del proyecto PC, no un comando ya disponible en este repositorio.**

## 6. Importar el modelo Qwen

Una vez instalada una versión de la APK que incluya la interfaz nueva y el motor JNI:

1. Abre JARVIS NEXUS.
2. Pulsa **IMPORTAR QWEN GGUF**.
3. Selecciona el archivo `.gguf` desde el selector de Android.
4. Espera a que termine la copia.
5. Envía un mensaje de prueba.

Si el botón no aparece, comprueba que se haya empaquetado la versión actual de `android/assets/index.html` **y** de `MainActivity.java`. La interfaz puede ocultar el botón si no detecta el puente Android.

Que la APK abra no demuestra todavía que la biblioteca JNI cargue o que el modelo genere respuestas. Para el modo realmente sin Internet, prueba con Wi-Fi y datos móviles desactivados, después de importar el modelo.

## 7. Crea tu propio JARVIS

Puedes personalizar:

- **Nombre, textos y colores:** `android/assets/index.html`.
- **Acciones Android y permisos:** `MainActivity.java` y `AndroidManifest.xml`.
- **Modelo local:** código JNI, configuración de llama.cpp y archivo GGUF.
- **Servidor web opcional:** `server.py` y `core.py`.

Si cambias el nombre del paquete Android, deberás actualizar de forma consistente el manifest, los paquetes Java, la configuración de compilación y los nombres de las funciones JNI cuando corresponda.

Empieza con cambios pequeños, prueba y guarda versiones con Git.

## 8. Solución de problemas

| Problema | Qué comprobar |
| --- | --- |
| `d8` falla con `NullPointerException` | Versión de D8/R8, JDK y entrada de clases; es un fallo de la herramienta, no del GGUF |
| Falta `android.jar` | Instala Android SDK Platform y configura la ruta correcta |
| No aparece “IMPORTAR QWEN GGUF” | Asset HTML antiguo o puente Java ausente |
| `UnsatisfiedLinkError` | ABI ARM64, nombres SONAME/NEEDED, bibliotecas empaquetadas y compatibilidad NDK |
| APK firma correctamente pero no responde | La firma no valida la ejecución del motor; revisa logs de Android |
| `Address already in use` | El servidor opcional de Python ya ocupa el puerto |
| No hay memoria suficiente | Prueba un modelo GGUF más pequeño y límites de contexto/tokens apropiados |

## 9. Seguridad, distribución y código abierto

- Nunca subas `.env`, claves API, tokens, contraseñas, claves privadas, keystores ni datos personales.
- No reutilices la contraseña de depuración `android` para una publicación real.
- Verifica las licencias de llama.cpp, modelos GGUF y demás dependencias antes de redistribuir.
- No afirmes que el proyecto es de código abierto bajo una licencia concreta hasta incluir un archivo `LICENSE`. Puedes elegir, por ejemplo, Apache-2.0 o MIT, tras revisar las obligaciones de terceros.
- Antes de publicar una APK, verifica la firma, las bibliotecas nativas, los permisos y el funcionamiento sin Internet.

## Revisiones de calidad automatizadas

La rama de auditoría contiene `scripts/check-project.py` y un flujo de GitHub Actions que comprueba sintaxis JavaScript, Python y Bash, compila Java para Android y empaqueta una APK universal ligera usando una firma efímera de CI. Consultá [la auditoría del 5 de diciembre](AUDITORIA-2026-12-05.md).

El script universal está en `scripts/build-android-universal.sh` y admite las rutas `JARVIS_ANDROID_JAR`, `JARVIS_JAVA_API`, `JARVIS_R8_JAR` y `JARVIS_KEYSTORE`. Por defecto usa herramientas Termux; la CI puede aportar rutas del SDK.

## 10. Próximos pasos del proyecto

1. Resolver y verificar la generación DEX en Termux.
2. Probar carga JNI e importación GGUF en Android real.
3. Crear configuración Gradle y compilación NDK reproducible en PC.
4. Automatizar pruebas y compilaciones.
5. Añadir `LICENSE`, instrucciones para contribuir y una primera versión pública.

**Idea central:** JARVIS NEXUS debe ser un punto de partida comprensible para que cada persona construya su propio asistente.
