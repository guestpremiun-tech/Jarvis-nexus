#!/usr/bin/env python3
"""Comprobaciones estaticas de JARVIS NEXUS (sin APIs ni SDK Android)."""
from __future__ import annotations

import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
CHECKS = 0


def check(condition: bool, detail: str) -> None:
    global CHECKS
    if not condition:
        raise AssertionError(detail)
    CHECKS += 1
    print("OK:", detail)


def read(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


def check_python() -> None:
    for filename in ("core.py", "local_engine.py", "server.py"):
        compile(read(filename), filename, "exec")
        check(True, "Python sintaxis: " + filename)


def check_manifest() -> None:
    manifest = ET.fromstring(read("android/AndroidManifest.xml"))
    sdk = manifest.find("uses-sdk")
    check(sdk is not None, "uses-sdk presente")
    check(sdk.attrib.get(ANDROID_NS + "minSdkVersion") == "26",
          "Android 8+ / API 26")
    check(int(manifest.attrib.get(ANDROID_NS + "versionCode", "0")) >= 2,
          "VersionCode permite actualizar APK instalada")
    application = manifest.find("application")
    check(application is not None, "Aplicacion Android declarada")
    check(application.attrib.get(ANDROID_NS + "usesCleartextTraffic") == "false",
          "APK no permite HTTP sin cifrar")
    tts = manifest.find("./queries/intent/action")
    check(any(action.attrib.get(ANDROID_NS + "name") ==
              "android.intent.action.TTS_SERVICE"
              for action in manifest.findall("./queries/intent/action")),
          "Consulta de motor TextToSpeech declarada")


def check_javascript() -> None:
    java = read("android/src/com/jarvis/nexus/MainActivity.java")
    methods = set(re.findall(
        r"@JavascriptInterface\s+public\s+\w+\s+(\w+)\s*\(", java))
    check(bool(methods), "Puente Android exportado")
    for relative in ("android/assets/index.html", "app/index.html"):
        html = read(relative)
        scripts = re.findall(r"<script[^>]*>(.*?)</script>", html,
                             re.IGNORECASE | re.DOTALL)
        check(bool(scripts), "Script presente: " + relative)
        javascript = "\n".join(scripts)
        defined = set(re.findall(
            r"(?:async\s+)?function\s+([\w$]+)\s*\(", javascript))
        calls = set(re.findall(r'onclick="([\w$]+)\s*\(', html))
        missing = calls - defined
        check(not missing, "Controles definidos en " + relative +
              (": " + ", ".join(sorted(missing)) if missing else ""))
        if relative.startswith("android/"):
            called_bridge = set(re.findall(
                r"(?:window\.)?JarvisDevice\.(\w+)\b", javascript))
            missing_bridge = called_bridge - methods
            check(not missing_bridge,
                  "Puente JS/Java coincide" +
                  (": " + ", ".join(sorted(missing_bridge))
                   if missing_bridge else ""))
        if shutil.which("node"):
            with tempfile.TemporaryDirectory() as tempdir:
                target = Path(tempdir) / "inline.js"
                target.write_text(javascript, encoding="utf-8")
                result = subprocess.run(
                    ["node", "--check", str(target)],
                    capture_output=True, text=True, check=False)
                check(result.returncode == 0,
                      "JavaScript sintaxis: " + relative + " " +
                      result.stderr.strip()[:250])
        else:
            print("AVISO: instalar Node.js para validar sintaxis JS: " + relative)


def check_build() -> None:
    for relative in ("build-jarvis.sh",
                     "scripts/build-android-arm32.sh",
                     "scripts/build-android-universal.sh"):
        shell = read(relative)
        check("pass:android" not in shell, "Sin clave fija: " + relative)
        if shutil.which("bash"):
            completed = subprocess.run(
                ["bash", "-n", str(ROOT / relative)],
                capture_output=True, text=True, check=False)
            check(completed.returncode == 0,
                  "Bash sintaxis: " + relative + " " +
                  completed.stderr.strip()[:250])
    universal = read("scripts/build-android-universal.sh")
    check("armeabi-v7a" in universal and "arm64-v8a" in universal,
          "Compilador universal contempla ambas ABI")
    check('mv -f -- "$SIGNED" "$OUT"' in universal,
          "APK final solo se reemplaza tras validacion")
    native = read("android/native/jarvis_llama.cpp")
    check("NewStringUTF(output.c_str())" not in native,
          "JNI no pasa bytes UTF-8 arbitrarios a NewStringUTF")
    check("llama_sampler_free(sampler)" in native,
          "JNI libera el sampler")


def main() -> int:
    try:
        check_python()
        check_manifest()
        check_javascript()
        check_build()
    except (AssertionError, OSError, ET.ParseError, SyntaxError) as error:
        print("FALLO:", error, file=sys.stderr)
        return 1
    print("Comprobaciones completadas:", CHECKS)
    print("Nota: no sustituyen compilar APK ni probar JNI/voz en Android real.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
