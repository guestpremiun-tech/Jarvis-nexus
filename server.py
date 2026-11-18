import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from core import ask_jarvis, get_status
from local_engine import get_local_status


class JarvisHandler(BaseHTTPRequestHandler):

    def send_json(self, data, status=200):
        body = json.dumps(
            data,
            ensure_ascii=False
        ).encode("utf-8")

        self.send_response(status)
        self.send_header(
            "Content-Type",
            "application/json; charset=utf-8"
        )
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "http://127.0.0.1:8000")
        self.send_header(
            "Access-Control-Allow-Methods",
            "GET, POST, OPTIONS"
        )
        self.send_header(
            "Access-Control-Allow-Headers",
            "Content-Type"
        )
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        self.send_json({"ok": True})

    # CONSULTAR ESTADO DE LOS MODELOS
    def do_GET(self):
        if self.path == "/status":
            status = get_status()
            status["local"] = get_local_status()
            self.send_json(status)

        elif self.path == "/":
            self.send_json({
                "ok": True,
                "name": "JARVIS NEXUS",
                "status": "ONLINE",
                "status_url": "/status",
                "chat_url": "/chat"
            })

        else:
            self.send_json({
                "ok": False,
                "answer": "Ruta desconocida"
            }, 404)

    # CHAT CON JARVIS
    def do_POST(self):
        if self.path != "/chat":
            self.send_json({
                "ok": False,
                "answer": "Ruta desconocida"
            }, 404)
            return

        try:
            size = int(
                self.headers.get("Content-Length", "0")
            )

            if size < 1 or size > 20000:
                self.send_json({
                    "ok": False,
                    "answer": "Solicitud inválida"
                }, 400)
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

            history = data.get("history", [])

            if not message or len(message) > 4000:
                self.send_json({
                    "ok": False,
                    "answer": "Mensaje vacío o demasiado largo"
                }, 400)
                return

            if not isinstance(history, list) or len(history) > 20:
                history = []

            safe_history = []

            for item in history:
                if (
                    isinstance(item, dict)
                    and item.get("role") in ("user", "assistant")
                    and isinstance(item.get("content"), str)
                ):
                    safe_history.append({
                        "role": item["role"],
                        "content": item["content"][:4000]
                    })

            result = ask_jarvis(
                safe_history,
                message
            )

            self.send_json(result)

        except Exception as error:
            print(
                "[SERVER ERROR]",
                type(error).__name__,
                str(error)[:300]
            )

            self.send_json({
                "ok": False,
                "answer": "Error interno del servidor."
            }, 500)

    def log_message(self, format, *args):
        print("[JARVIS]", format % args)


if __name__ == "__main__":

    print("================================")
    print("       JARVIS NEXUS")
    print("================================")

    print("[SISTEMA] Qwen local se iniciará al recibir el primer mensaje.")

    server = ThreadingHTTPServer(
        ("127.0.0.1", 8000),
        JarvisHandler
    )

    print("[SERVIDOR] JARVIS conectado.")
    print("[CHAT] http://127.0.0.1:8000/chat")
    print("[ESTADO] http://127.0.0.1:8000/status")
    print("[SISTEMA] Presiona CTRL+C para detener.")

    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[JARVIS] Cerrando servidor...")
    finally:
        server.server_close()
