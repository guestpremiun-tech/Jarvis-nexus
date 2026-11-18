"""Servidor web local JARVIS NEXUS 2.0 (solo loopback, misma procedencia)."""
import hmac
import json
import secrets
import threading
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from core import ask_jarvis, get_status
from local_engine import get_local_status

VERSION = "2.0.0-beta"
ROOT = Path(__file__).resolve().parent
WEB_UI = ROOT / "app" / "index.html"
SESSION_TOKEN = secrets.token_urlsafe(32)
INFERENCE_GATE = threading.BoundedSemaphore(1)
MAX_BODY_BYTES = 20000


class JarvisHandler(BaseHTTPRequestHandler):
    """No habilita CORS: la interfaz se sirve desde el mismo origen local."""

    def _send(self, body, status=200, content_type="application/json; charset=utf-8"):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Cross-Origin-Resource-Policy", "same-origin")
        self.end_headers()
        self.wfile.write(body)

    def send_json(self, data, status=200):
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self._send(body, status)

    def _trusted_host(self):
        host = self.headers.get("Host", "").lower().strip()
        port = self.server.server_port
        return host in (f"127.0.0.1:{port}", f"localhost:{port}")

    def _trusted_origin(self):
        origin = self.headers.get("Origin")
        if origin is None:
            return True  # Scripts locales; aún necesitan token y cabecera propia.
        port = self.server.server_port
        return origin.lower() in (f"http://127.0.0.1:{port}", f"http://localhost:{port}")

    def _allow_request(self):
        if not self._trusted_host():
            self.send_json({"ok": False, "answer": "Host no autorizado"}, 403)
            return False
        return True

    def do_OPTIONS(self):
        # No autorizar solicitudes cross-origin ni el origen opaco "null".
        self.send_json({"ok": False, "answer": "Usa la interfaz local /"}, 403)

    def do_GET(self):
        if not self._allow_request():
            return
        path = self.path.split("?", 1)[0]
        if path in ("/", "/index.html"):
            try:
                html = WEB_UI.read_bytes()
            except OSError:
                self.send_json({"ok": False, "answer": "Interfaz no encontrada"}, 503)
                return
            self._send(html, content_type="text/html; charset=utf-8")
        elif path == "/session":
            if not self._trusted_origin():
                self.send_json({"ok": False}, 403)
                return
            self.send_json({"ok": True, "token": SESSION_TOKEN, "version": VERSION})
        elif path == "/status":
            status = get_status()
            status["local"] = get_local_status()
            status["version"] = VERSION
            self.send_json(status)
        else:
            self.send_json({"ok": False, "answer": "Ruta desconocida"}, 404)

    def do_POST(self):
        if not self._allow_request():
            return
        if self.path != "/chat":
            self.send_json({"ok": False, "answer": "Ruta desconocida"}, 404)
            return
        if not self._trusted_origin():
            self.send_json({"ok": False, "answer": "Origen no autorizado"}, 403)
            return
        token = self.headers.get("X-Jarvis-Token", "")
        if (self.headers.get("X-Jarvis-Client") != "jarvis-web-v2"
                or not hmac.compare_digest(token, SESSION_TOKEN)):
            self.send_json({"ok": False, "answer": "Sesión no autorizada"}, 403)
            return
        content_type = self.headers.get("Content-Type", "").split(";", 1)[0].strip().lower()
        if content_type != "application/json":
            self.send_json({"ok": False, "answer": "Se requiere application/json"}, 415)
            return
        try:
            size = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            self.send_json({"ok": False, "answer": "Longitud inválida"}, 400)
            return
        if not 1 <= size <= MAX_BODY_BYTES:
            self.send_json({"ok": False, "answer": "Solicitud demasiado grande o vacía"}, 400)
            return
        try:
            data = json.loads(self.rfile.read(size).decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            self.send_json({"ok": False, "answer": "JSON inválido"}, 400)
            return
        if not isinstance(data, dict):
            self.send_json({"ok": False, "answer": "Se esperaba un objeto JSON"}, 400)
            return
        raw_message = data.get("message", "")
        if not isinstance(raw_message, str):
            self.send_json({"ok": False, "answer": "El mensaje debe ser texto"}, 400)
            return
        message = raw_message.strip()
        if not message or len(message) > 4000:
            self.send_json({"ok": False, "answer": "Mensaje vacío o demasiado largo"}, 400)
            return
        history = data.get("history", [])
        if not isinstance(history, list) or len(history) > 20:
            self.send_json({"ok": False, "answer": "Historial inválido"}, 400)
            return
        safe_history = []
        for item in history:
            if (isinstance(item, dict)
                    and item.get("role") in ("user", "assistant")
                    and isinstance(item.get("content"), str)):
                safe_history.append({
                    "role": item["role"],
                    "content": item["content"][:4000]
                })
        if not INFERENCE_GATE.acquire(blocking=False):
            self.send_json({"ok": False, "answer": "JARVIS está ocupado. Reintenta en unos segundos."}, 429)
            return
        try:
            try:
                result = ask_jarvis(safe_history, message)
                self.send_json(result)
            except Exception as error:
                print("[SERVER ERROR]", type(error).__name__)
                self.send_json({"ok": False, "answer": "Error interno del servidor."}, 500)
        finally:
            INFERENCE_GATE.release()

    def log_message(self, format, *args):
        # No registrar conversaciones ni cabeceras de autenticación.
        print("[JARVIS]", format % args)


if __name__ == "__main__":
    print("JARVIS NEXUS", VERSION)
    print("Interfaz local: http://127.0.0.1:8000/")
    print("Los motores locales se inician bajo demanda.")
    server = ThreadingHTTPServer(("127.0.0.1", 8000), JarvisHandler)
    server.daemon_threads = True
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[JARVIS] Cerrando servidor...")
    finally:
        server.server_close()
