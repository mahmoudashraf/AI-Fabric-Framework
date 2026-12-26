"""Isolated drill. Reserve before forwarding, even across interrupted retries."""
from contextlib import contextmanager
import fcntl
import hmac
import http.client
from http.server import BaseHTTPRequestHandler
import json
import os
from pathlib import Path
import socketserver
import threading

CHAT = "gpt-5.4-mini-2026-03-17"
VEGA = "gpt-5.4-2026-03-05"
EMBED = "text-embedding-3-small"
# Standard rates, nano USD/token. Never assume cached inputs.
RATES = {CHAT: (750, 4500), VEGA: (2500, 15000), EMBED: (20, 0)}
LIMIT = 500_000_000  # nano USD
CONSOLE_BASE = 11_380_200  # retained drill charges, never reset on retry
CONSOLE_LIMIT = CONSOLE_BASE + 100_000_000
LEDGER = Path("/etc/loomai/staging-candidate/.support-rebuild-1219.usage")


def record(change, path=LEDGER, *, ceiling=LIMIT):
    with path.open("a+b") as f:
        fcntl.flock(f, fcntl.LOCK_EX)
        f.seek(0)
        total = sum(int(row) for row in f)
        if not 0 <= total + change <= min(ceiling, LIMIT):
            raise ValueError("Drill limit")
        if change:
            f.write(f"{change}\n".encode())
            f.flush()
            os.fsync(f.fileno())
        return total + change


def reserve(path, data, raw_size, *, chat=CHAT):
    if chat == CHAT and path == "/v1/embeddings" and data.get("model") == EMBED:
        return 20 * (raw_size + 256)
    if path != "/v1/chat/completions" or chat not in (CHAT, VEGA) or data.get("model") != chat:
        raise ValueError("Wrong operation")
    if data.get("service_tier", "default") != "default" or not 0 < raw_size <= 150000:
        raise ValueError("Unsupported price tier or context size")
    if "max_completion_tokens" in data and "max_tokens" in data:
        raise ValueError("Ambiguous completion limit")
    if set(data) & {"tools", "audio", "web_search_options", "stream_options"} or data.get("stream") or data.get("n", 1) != 1:
        raise ValueError("Not a text completion")
    if not all(isinstance(m["content"], str) for m in data["messages"]) or len(data["messages"]) > 64:
        raise ValueError("Unsupported messages")
    limit = data.get("max_completion_tokens", data.get("max_tokens"))
    if type(limit) is not int or not 0 < limit <= 8192:
        raise ValueError("Missing output limit")
    input_rate, output_rate = RATES[chat]
    return input_rate * (raw_size + 4096) + output_rate * limit


class Meter(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_POST(self):
        if not hmac.compare_digest(self.headers.get("Authorization", ""), "Bearer " + self.server.token):
            self.send_error(403)
            return
        upstream = http.client.HTTPSConnection("api.openai.com", timeout=65)
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= 150000:
                raise ValueError("Bad size")
            data = json.loads(self.rfile.read(size))
            if self.path == "/v1/chat/completions":
                data["store"] = False
            raw = json.dumps(data, allow_nan=False, ensure_ascii=False).encode()
            hold = reserve(self.path, data, len(raw), chat=self.server.chat)
            record(hold, self.server.ledger, ceiling=self.server.ceiling)
            upstream.request("POST", self.path, raw, {"Authorization": "Bearer " + self.server.key,
                                                       "Content-Type": "application/json"})
            result = upstream.getresponse()
            if result.status != 200:
                print("Provider HTTP", result.status, flush=True)
                self.send_error(502)
                return
            content = result.read(2_000_000)
            receipt = json.loads(content)
            usage = receipt["usage"]
            inp, out = usage["prompt_tokens"], usage.get("completion_tokens", 0)
            input_rate, output_rate = RATES[data["model"]]
            cost = input_rate * inp + output_rate * out
            if not (receipt["model"] == data["model"] and 0 < cost <= hold and
                    inp + out == usage["total_tokens"] and inp > 0 and out >= 0):
                raise ValueError("Unexpected receipt")
            total = record(cost - hold, self.server.ledger, ceiling=self.server.ceiling)
            print("Provider", data["model"], inp, out, "cumulative nano USD", total, flush=True)
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(content)))
            self.end_headers()
            self.wfile.write(content)
        except Exception as e:
            print("Meter stopped:", type(e).__name__, e.__traceback__.tb_lineno, flush=True)
            self.send_error(429)
        finally:
            upstream.close()


class Server(socketserver.UnixStreamServer):
    def get_request(self):
        connection, _ = super().get_request()
        connection.settimeout(10)
        return connection, ("local", 0)

    def handle_error(self, *_):
        pass


@contextmanager
def serve(socket, key, token, *, chat=CHAT, ledger=LEDGER, ceiling=CONSOLE_LIMIT):
    if chat not in (VEGA, CHAT) or (chat == VEGA and (ledger == LEDGER or ceiling > 300_000_000)):
        raise ValueError("Recovery requires a separate ledger and bounded model")
    with Server(str(socket), Meter) as server:
        server.key, server.token = key, token
        server.chat, server.ledger, server.ceiling = chat, ledger, ceiling
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield
        finally:
            server.shutdown()
            thread.join()
            print("Total reserved/charged nano USD:", record(0, ledger), flush=True)
