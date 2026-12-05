import atexit
import json
import subprocess
import threading
import time
import urllib.request
import urllib.error
from pathlib import Path

BASE = Path(__file__).resolve().parent
LLAMA = Path.home() / "llama.cpp" / "build" / "bin" / "llama-server"
MODEL = BASE / "models" / "jarvis-qwen-0.5b-q4.gguf"

HOST = "127.0.0.1"
PORT = 8080
API = f"http://{HOST}:{PORT}"

_lock = threading.Lock()
_process = None


def _stop_owned_engine():
    """Detener solo el llama-server que inicio este proceso, no uno externo."""
    process = _process
    if process is None or process.poll() is not None:
        return
    process.terminate()
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait(timeout=3)


atexit.register(_stop_owned_engine)


def _health():
    try:
        # Evitar enviar chats a otro servicio que ocupe 127.0.0.1:8080.
        req = urllib.request.Request(API + "/v1/models")
        with urllib.request.urlopen(req, timeout=3) as response:
            if response.status != 200:
                return False
            catalog = json.loads(response.read(65536).decode("utf-8"))
        return any(item.get("id") == "jarvis-qwen"
                   for item in catalog.get("data", []) if isinstance(item, dict))
    except Exception:
        return False


def _start():
    global _process

    with _lock:
        if _health():
            return

        if not LLAMA.exists():
            raise RuntimeError("No se encuentra llama-server.")

        if not MODEL.exists():
            raise RuntimeError("No se encuentra el modelo Qwen.")

        if _process is not None and _process.poll() is None:
            pass
        else:
            log_path = BASE / "logs" / "llama-server.log"
            log_path.parent.mkdir(parents=True, exist_ok=True)
            # La salida de llama.cpp puede crecer indefinidamente.
            if log_path.is_file() and log_path.stat().st_size > 2 * 1024 * 1024:
                rotated = log_path.with_name("llama-server.previous.log")
                log_path.replace(rotated)

            command = [
                str(LLAMA),
                "-m", str(MODEL),
                "--host", HOST,
                "--port", str(PORT),
                "--ctx-size", "1024",
                "--threads", "2",
                "--threads-batch", "2",
                "--batch-size", "128",
                "--ubatch-size", "64",
                "--parallel", "1",
                "--cache-type-k", "q8_0",
                "--cache-type-v", "q8_0",
                "--alias", "jarvis-qwen",
                "--jinja"
            ]

            with open(log_path, "a", encoding="utf-8") as log:
                _process = subprocess.Popen(
                    command,
                    cwd=str(BASE),
                    stdin=subprocess.DEVNULL,
                    stdout=log,
                    stderr=subprocess.STDOUT,
                    start_new_session=True
                )

        deadline = time.time() + 180

        while time.time() < deadline:
            if _health():
                return

            if _process is not None and _process.poll() is not None:
                raise RuntimeError(
                    "llama-server terminó. Revisa logs/llama-server.log"
                )

            time.sleep(2)

        _stop_owned_engine()
        raise RuntimeError(
            "Qwen tardó demasiado en iniciar. Revisa logs/llama-server.log"
        )


def ask_local(history, message):
    _start()

    messages = [
        {
            "role": "system",
            "content": (
                "Eres JARVIS NEXUS, un asistente de inteligencia artificial "
                "local basado en el modelo Qwen. "
                "No afirmes que fuiste creado por Anthropic, OpenAI, Google "
                "ni otra empresa. "
                "No inventes tu origen, capacidades, datos ni acciones. "
                "Si desconoces algo, dilo claramente. "
                "Responde siempre en español, con claridad y precisión."
            )
        }
    ]

    # Con 1024 tokens de contexto, reenviar 10 turnos de 2000 caracteres
    # puede sobrepasar la ventana del modelo. Priorizar los mas recientes.
    recent = []
    budget = 900
    for item in reversed(history[-8:]):
        if not isinstance(item, dict) or budget <= 0:
            continue
        role = item.get("role")
        content = item.get("content")
        if role not in ("user", "assistant") or not isinstance(content, str):
            continue
        content = content.strip()
        if not content:
            continue
        excerpt = content[:min(len(content), budget, 450)]
        recent.append({"role": role, "content": excerpt})
        budget -= len(excerpt)
    messages.extend(reversed(recent))

    # Limite conservador por caracteres; el limite real depende del tokenizer.
    messages.append({"role": "user", "content": message[:1200]})

    payload = {
        "model": "jarvis-qwen",
        "messages": messages,
        "temperature": 0.7,
        "max_tokens": 160,
        "stream": False
    }

    data = json.dumps(payload).encode("utf-8")

    req = urllib.request.Request(
        API + "/v1/chat/completions",
        data=data,
        headers={"Content-Type": "application/json"},
        method="POST"
    )

    try:
        with urllib.request.urlopen(req, timeout=180) as response:
            raw = response.read(131073)
            if len(raw) > 131072:
                raise RuntimeError("Respuesta local excede el limite permitido")
            result = json.loads(raw.decode("utf-8"))

        answer = result["choices"][0]["message"]["content"]

        if not isinstance(answer, str) or not answer.strip():
            raise RuntimeError("Qwen devolvió una respuesta vacía.")

        return answer.strip()

    except Exception as error:
        raise RuntimeError(
            f"Error al consultar Qwen: {type(error).__name__}: {error}"
        ) from error


def get_local_status():
    """Read-only status: never start the model just to render the HUD."""
    installed = MODEL.is_file()
    return {
        "model": MODEL.name,
        "model_installed": installed,
        "model_bytes": MODEL.stat().st_size if installed else 0,
        "engine_installed": LLAMA.is_file(),
        "engine_running": _health(),
        "mode": "Termux / llama.cpp",
    }
