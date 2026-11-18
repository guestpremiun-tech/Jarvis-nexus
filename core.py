import os
import re
import time
import threading
from pathlib import Path

try:
    from dotenv import load_dotenv
except ImportError:
    load_dotenv = None

if load_dotenv is not None:
    load_dotenv(Path(__file__).resolve().parent / ".env")

VERSION = "2.0.0-beta"
GEMINI_KEY = os.getenv("GEMINI_API_KEY")
OPENAI_KEY = os.getenv("OPENAI_API_KEY")

# Modelos preferidos: solo se consideran si aparecen
# en el catálogo real de la cuenta.
GEMINI_PRIORITY = [
    "gemini-2.5-flash",
    "gemini-2.5-flash-lite",
    "gemini-3.1-flash-lite-preview",
    "gemini-3-flash-preview",
    "gemini-2.5-pro",
]

OPENAI_PRIORITY = [
    "gpt-5.5",
    "gpt-5-mini",
    "gpt-4.1-mini",
    "gpt-4o-mini",
]

MAX_TESTS_PER_PROVIDER = 5
SCAN_INTERVAL = 900

SYSTEM_PROMPT = """
Eres JARVIS NEXUS, un asistente inteligente.
Tu identidad es JARVIS.
Responde en español, con claridad y precisión.
Adapta la extensión de tus respuestas a la pregunta.
"""

_lock = threading.RLock()
_scan_running = False
_scan_finished = False
_scanner_started = False
_last_scan = None
_scan_event = threading.Event()

_status = {
    "gemini": {},
    "openai": {},
    "errors": {},
}


def safe_error(error):
    message = str(error)

    message = re.sub(
        r"(sk-[A-Za-z0-9_-]{10,}|AIza[A-Za-z0-9_-]{10,})",
        "[CLAVE OCULTA]",
        message
    )

    for secret in (GEMINI_KEY, OPENAI_KEY):
        if secret:
            message = message.replace(secret, "[CLAVE OCULTA]")
    message = re.sub(r"(?i)\b(?:bearer\s+)[^\s,;]+", "Bearer [CLAVE OCULTA]", message)
    message = re.sub(
        r"(?i)\b(api[_-]?key|token|secret|password)\b\s*[:=]\s*[^\s,;]+",
        lambda match: match.group(1) + "=[CLAVE OCULTA]",
        message
    )
    return message[:350]


def get_gemini_client():
    if not GEMINI_KEY:
        raise RuntimeError("Falta GEMINI_API_KEY")

    try:
        from google import genai
    except ImportError as error:
        raise RuntimeError("Instala google-genai para usar Gemini") from error
    return genai.Client(api_key=GEMINI_KEY)


def get_openai_client():
    if not OPENAI_KEY:
        raise RuntimeError("Falta OPENAI_API_KEY")

    try:
        from openai import OpenAI
    except ImportError as error:
        raise RuntimeError("Instala openai para usar OpenAI") from error
    return OpenAI(api_key=OPENAI_KEY)


def discover_gemini():
    client = get_gemini_client()
    discovered = []

    for item in client.models.list():
        name = (item.name or "").replace("models/", "")
        actions = item.supported_actions or []

        if (
            name
            and "generateContent" in actions
            and name not in discovered
        ):
            discovered.append(name)

    ordered = [
        model for model in GEMINI_PRIORITY
        if model in discovered
    ]

    remaining = sorted(
        model for model in discovered
        if model not in ordered
    )

    return (ordered + remaining)[:MAX_TESTS_PER_PROVIDER]


def discover_openai():
    client = get_openai_client()

    discovered = []

    for item in client.models.list():
        name = item.id

        if (
            name
            and name.startswith("gpt-")
            and name not in discovered
        ):
            discovered.append(name)

    ordered = [
        model for model in OPENAI_PRIORITY
        if model in discovered
    ]

    remaining = sorted(
        model for model in discovered
        if model not in ordered
    )

    return (ordered + remaining)[:MAX_TESTS_PER_PROVIDER]


def test_gemini(model):
    client = get_gemini_client()

    response = client.models.generate_content(
        model=model,
        contents="Responde solamente: OK",
        config={"max_output_tokens": 16}
    )

    if not response.text:
        raise RuntimeError("Respuesta vacía")

    return True


def test_openai(model):
    client = get_openai_client()

    response = client.responses.create(
        model=model,
        input="Responde solamente: OK",
        max_output_tokens=16
    )

    if not response.output_text:
        raise RuntimeError("Respuesta vacía")

    return True


def scan_provider(provider, discover, tester):
    results = {}

    try:
        models = discover()

        if not models:
            raise RuntimeError(
                "No se encontraron modelos compatibles"
            )

        for model in models:
            try:
                print(f"[ESCANER {provider.upper()}] {model}")

                tester(model)

                results[model] = {
                    "available": True,
                    "state": "DISPONIBLE",
                    "error": None
                }

                print(f"[MODELO OK] {model}")

            except Exception as error:
                detail = safe_error(error)

                results[model] = {
                    "available": False,
                    "state": "NO DISPONIBLE",
                    "error": detail
                }

                print(f"[MODELO ERROR] {model}: {detail}")

        with _lock:
            _status[provider] = results
            _status["errors"].pop(provider, None)

    except Exception as error:
        detail = safe_error(error)

        with _lock:
            _status["errors"][provider] = detail

        print(f"[ESCANER {provider.upper()} FALLÓ] {detail}")


def scan_models():
    global _scan_running
    global _scan_finished
    global _last_scan

    with _lock:
        if _scan_running:
            return

        _scan_running = True
        _scan_event.clear()

    print("\n===== JARVIS NEXUS: ESCANEO AUTOMÁTICO =====")

    try:
        scan_provider(
            "gemini",
            discover_gemini,
            test_gemini
        )

        scan_provider(
            "openai",
            discover_openai,
            test_openai
        )

        with _lock:
            _last_scan = time.strftime(
                "%Y-%m-%d %H:%M:%S"
            )

            _scan_finished = True

        print("===== ESCANEO COMPLETADO =====\n")

    finally:
        with _lock:
            _scan_running = False

        _scan_event.set()


def start_scanner():
    global _scanner_started

    with _lock:
        if _scanner_started:
            return

        _scanner_started = True

    def worker():
        while True:
            scan_models()
            time.sleep(SCAN_INTERVAL)

    thread = threading.Thread(
        target=worker,
        daemon=True,
        name="JarvisModelScanner"
    )

    thread.start()

    print("[JARVIS] Escáner automático iniciado")


def ensure_scan():
    with _lock:
        finished = _scan_finished
        running = _scan_running

    if finished:
        return

    if running:
        _scan_event.wait(timeout=60)
        return

    scan_models()


def get_status():
    with _lock:
        return {
            "ok": True,
            "version": VERSION,
            "scanning": _scan_running,
            "scan_finished": _scan_finished,
            "last_scan": _last_scan,
            "interval_seconds": SCAN_INTERVAL,
            "gemini": {
                k: dict(v)
                for k, v in _status["gemini"].items()
            },
            "openai": {
                k: dict(v)
                for k, v in _status["openai"].items()
            },
            "errors": dict(_status["errors"])
        }


def update_model_status(
    provider,
    model,
    available,
    error=None
):
    with _lock:
        _status[provider][model] = {
            "available": available,
            "state": (
                "DISPONIBLE"
                if available
                else "NO DISPONIBLE"
            ),
            "error": safe_error(error) if error else None
        }


def get_working_models(provider, candidates=None):
    ensure_scan()

    with _lock:
        current = dict(_status[provider])

    return [
        model
        for model, info in current.items()
        if info.get("available") is True
    ]


def build_gemini_history(history, message):
    contents = []

    for item in history[-12:]:
        role = (
            "model"
            if item.get("role") == "assistant"
            else "user"
        )

        contents.append({
            "role": role,
            "parts": [{
                "text": str(item.get("content", ""))
            }]
        })

    contents.append({
        "role": "user",
        "parts": [{"text": message}]
    })

    return contents


def ask_gemini(history, message):
    client = get_gemini_client()

    models = get_working_models(
        "gemini",
        GEMINI_PRIORITY
    )

    errors = []

    contents = build_gemini_history(
        history,
        message
    )

    for model in models:
        try:
            print(f"[JARVIS GEMINI] Usando {model}")

            response = client.models.generate_content(
                model=model,
                contents=contents,
                config={
                    "system_instruction": SYSTEM_PROMPT
                }
            )

            if response.text:
                update_model_status(
                    "gemini",
                    model,
                    True
                )

                return response.text, model

            raise RuntimeError("Respuesta vacía")

        except Exception as error:
            detail = safe_error(error)

            print(f"[GEMINI FALLBACK] {model}: {detail}")

            update_model_status(
                "gemini",
                model,
                False,
                error
            )

            errors.append(
                f"{model}: {type(error).__name__}"
            )

    raise RuntimeError(
        "Gemini sin modelos funcionales: "
        + "; ".join(errors)
    )


def ask_openai(history, message):
    client = get_openai_client()

    models = get_working_models(
        "openai",
        OPENAI_PRIORITY
    )

    messages = [
        {
            "role": "system",
            "content": SYSTEM_PROMPT
        }
    ]

    for item in history[-12:]:
        role = item.get("role", "user")

        if role not in ("user", "assistant"):
            continue

        messages.append({
            "role": role,
            "content": str(item.get("content", ""))
        })

    messages.append({
        "role": "user",
        "content": message
    })

    errors = []

    for model in models:
        try:
            print(f"[JARVIS OPENAI] Usando {model}")

            response = client.responses.create(
                model=model,
                input=messages
            )

            if response.output_text:
                update_model_status(
                    "openai",
                    model,
                    True
                )

                return response.output_text, model

            raise RuntimeError("Respuesta vacía")

        except Exception as error:
            detail = safe_error(error)

            print(f"[OPENAI FALLBACK] {model}: {detail}")

            update_model_status(
                "openai",
                model,
                False,
                error
            )

            errors.append(
                f"{model}: {type(error).__name__}"
            )

    raise RuntimeError(
        "OpenAI sin modelos funcionales: "
        + "; ".join(errors)
    )


def ask_jarvis(history, message):
    from local_engine import ask_local

    try:
        answer = ask_local(history, message)

        return {
            "ok": True,
            "answer": answer,
            "provider": "Local",
            "model": "Qwen 2.5 0.5B Q4"
        }

    except Exception as error:
        detail = safe_error(error)
        print(f"[JARVIS LOCAL ERROR] {detail}")

        return {
            "ok": False,
            "answer": (
                "No pude iniciar o consultar el modelo local. "
                "Revisa los registros del motor."
            ),
            "provider": "Local",
            "errors": [type(error).__name__]
        }
