#!/usr/bin/env python3
"""Mock MiniMax API server for local AutoWonder verification (stdlib only).

Serves the subset of the MiniMax HTTP surface the Community edition talks to:

  GET  /v1/api/openplatform/coding_plan/remains   M Plan Scale quota snapshot
  POST /anthropic/v1/messages                      Anthropic-compatible chat
  POST /v1/chat/completions                        OpenAI-compatible chat
  GET  /v1/models                                  model catalogue
  GET  /health                                     liveness probe

The remains endpoint is scenario driven so a verification run can exercise the
real error paths (cookie expired, unauthorized, rate limited) without touching
the live MiniMax service:

  * ``?scenario=<name>`` query parameter
  * ``X-Mock-Scenario: <name>`` request header

The query parameter wins when both are present. The default scenario is
``scale_live_percent``, which replays the exact live M Plan Scale payload.

Usage:
  python3 mock-platform/mock_minimax.py [--port 18991] [--token <bearer-token>]

Environment overrides:
  MOCK_MINIMAX_PORT            listen port (default 18991)
  MOCK_MINIMAX_TOKEN           accepted bearer token (default sk-cp-mock-minimax-token)
  MOCK_MINIMAX_REQUIRE_AUTH    set to 0 to disable the bearer check
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
FIXTURE_DIR = os.path.join(BASE_DIR, "fixtures")

DEFAULT_PORT = 18991
DEFAULT_TOKEN = "sk-cp-mock-minimax-token"
REMAINS_PATH = "/v1/api/openplatform/coding_plan/remains"
ANTHROPIC_MESSAGES_PATH = "/anthropic/v1/messages"
OPENAI_CHAT_PATH = "/v1/chat/completions"
MODELS_PATH = "/v1/models"
HEALTH_PATH = "/health"

DEFAULT_SCENARIO = "scale_live_percent"
SCENARIOS = (
    "scale_live_percent",
    "scale_high_usage",
    "scale_weekly_exhausted",
    "scale_count_based",
    "cookie_required_1004",
    "unauthorized_1008",
    "rate_limited_429",
)
# Scenarios that answer with a non-200 HTTP status.
SCENARIO_HTTP_STATUS = {
    "cookie_required_1004": 200,
    "unauthorized_1008": 200,
    "rate_limited_429": 429,
}

DEFAULT_MODEL = "MiniMax-M4"
SECONDARY_MODEL = "MiniMax-M3.1-Flash"
KNOWN_MODELS = (DEFAULT_MODEL, SECONDARY_MODEL)


def fixture_path(name: str) -> str:
    return os.path.join(FIXTURE_DIR, name + ".json")


def load_fixture(name: str) -> dict:
    """Load a JSON fixture by scenario name."""
    path = fixture_path(name)
    with open(path, "r", encoding="utf-8") as handle:
        return json.load(handle)


def load_template(name: str, default: str) -> str:
    path = os.path.join(FIXTURE_DIR, name + ".json")
    if not os.path.isfile(path):
        return default
    with open(path, "r", encoding="utf-8") as handle:
        data = json.load(handle)
    return str(data.get("text", default))


def estimate_tokens(text: str) -> int:
    """Deterministic token estimate (roughly 4 characters per token)."""
    if not text:
        return 0
    return max(1, len(text) // 4)


def extract_prompt(payload: dict) -> str:
    """Best-effort extraction of the user prompt from an Anthropic/OpenAI body."""
    if not isinstance(payload, dict):
        return ""
    messages = payload.get("messages")
    if isinstance(messages, list):
        parts = []
        for message in messages:
            if not isinstance(message, dict):
                continue
            content = message.get("content")
            if isinstance(content, str):
                parts.append(content)
            elif isinstance(content, list):
                for block in content:
                    if isinstance(block, dict) and isinstance(block.get("text"), str):
                        parts.append(block["text"])
        return "\n".join(parts)
    prompt = payload.get("prompt")
    if isinstance(prompt, str):
        return prompt
    return ""


class MockMiniMaxHandler(BaseHTTPRequestHandler):
    server_version = "MockMiniMax/1.0"
    protocol_version = "HTTP/1.1"

    # ─── plumbing ────────────────────────────────────────────────────
    def log_message(self, fmt, *args):  # noqa: A003 - stdlib signature
        if os.environ.get("MOCK_MINIMAX_VERBOSE", "0") not in ("1", "true", "TRUE", "yes"):
            return
        sys.stderr.write("[mock-minimax] " + (fmt % args) + "\n")

    def _send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_body(self) -> bytes:
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = 0
        if length <= 0:
            return b""
        return self.rfile.read(length)

    def _read_json_body(self) -> dict:
        raw = self._read_body()
        if not raw:
            return {}
        try:
            data = json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return {}
        return data if isinstance(data, dict) else {}

    # ─── auth ────────────────────────────────────────────────────────
    def _bearer_token(self) -> str:
        header = self.headers.get("Authorization") or ""
        if header.lower().startswith("bearer "):
            return header[7:].strip()
        return (self.headers.get("x-api-key") or "").strip()

    def _auth_ok(self) -> bool:
        if not self.server.require_auth:  # type: ignore[attr-defined]
            return True
        return self._bearer_token() == self.server.expected_token  # type: ignore[attr-defined]

    def _auth_error(self) -> None:
        self._send_json(
            401,
            {
                "base_resp": {"status_code": 1008, "status_msg": "invalid or missing bearer token"},
                "model_remains": [],
            },
        )

    # ─── routing ─────────────────────────────────────────────────────
    def do_GET(self):  # noqa: N802 - stdlib signature
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        query = parse_qs(parsed.query)

        if path == HEALTH_PATH:
            self._send_json(
                200,
                {
                    "status": "ok",
                    "service": "mock-minimax",
                    "port": self.server.server_address[1],  # type: ignore[attr-defined]
                    "default_scenario": DEFAULT_SCENARIO,
                    "scenarios": list(SCENARIOS),
                    "models": list(KNOWN_MODELS),
                },
            )
            return

        if path == MODELS_PATH:
            self._send_json(
                200,
                {
                    "object": "list",
                    "data": [
                        {"id": model, "object": "model", "owned_by": "minimax"}
                        for model in KNOWN_MODELS
                    ],
                },
            )
            return

        if path == REMAINS_PATH:
            self._handle_remains(query)
            return

        self._send_json(404, {"error": {"type": "not_found", "message": f"unknown path: {path}"}})

    def do_POST(self):  # noqa: N802 - stdlib signature
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"

        if path == ANTHROPIC_MESSAGES_PATH:
            self._handle_anthropic_messages()
            return
        if path == OPENAI_CHAT_PATH:
            self._handle_openai_chat()
            return

        self._send_json(404, {"error": {"type": "not_found", "message": f"unknown path: {path}"}})

    # ─── handlers ────────────────────────────────────────────────────
    def _handle_remains(self, query: dict) -> None:
        if not self._auth_ok():
            self._auth_error()
            return

        scenario = DEFAULT_SCENARIO
        header_scenario = (self.headers.get("X-Mock-Scenario") or "").strip()
        query_scenario = ""
        values = query.get("scenario") or query.get("mock_scenario") or []
        if values:
            query_scenario = values[0].strip()
        if query_scenario:
            scenario = query_scenario
        elif header_scenario:
            scenario = header_scenario

        if scenario not in SCENARIOS:
            self._send_json(
                400,
                {
                    "error": {
                        "type": "invalid_request_error",
                        "message": f"unknown scenario '{scenario}'",
                        "scenarios": list(SCENARIOS),
                    }
                },
            )
            return

        payload = load_fixture(scenario)
        status = SCENARIO_HTTP_STATUS.get(scenario, 200)
        self._send_json(status, payload)

    def _handle_anthropic_messages(self) -> None:
        if not self._auth_ok():
            self._auth_error()
            return

        body = self._read_json_body()
        model = str(body.get("model") or DEFAULT_MODEL)
        prompt = extract_prompt(body)
        text = load_template("anthropic_message", "[mock-minimax] {model} received {chars} characters.")
        text = text.replace("{model}", model).replace("{chars}", str(len(prompt)))

        input_tokens = estimate_tokens(prompt)
        output_tokens = estimate_tokens(text)
        self._send_json(
            200,
            {
                "id": "msg_mock_minimax_0001",
                "type": "message",
                "role": "assistant",
                "model": model,
                "content": [{"type": "text", "text": text}],
                "stop_reason": "end_turn",
                "stop_sequence": None,
                "usage": {
                    "input_tokens": input_tokens,
                    "output_tokens": output_tokens,
                    "total_tokens": input_tokens + output_tokens,
                },
            },
        )

    def _handle_openai_chat(self) -> None:
        if not self._auth_ok():
            self._auth_error()
            return

        body = self._read_json_body()
        model = str(body.get("model") or DEFAULT_MODEL)
        prompt = extract_prompt(body)
        text = load_template("chat_completion", "[mock-minimax] {model} received {chars} characters.")
        text = text.replace("{model}", model).replace("{chars}", str(len(prompt)))

        prompt_tokens = estimate_tokens(prompt)
        completion_tokens = estimate_tokens(text)
        self._send_json(
            200,
            {
                "id": "chatcmpl-mock-minimax-0001",
                "object": "chat.completion",
                "created": 1765065600,
                "model": model,
                "choices": [
                    {
                        "index": 0,
                        "message": {"role": "assistant", "content": text},
                        "finish_reason": "stop",
                    }
                ],
                "usage": {
                    "prompt_tokens": prompt_tokens,
                    "completion_tokens": completion_tokens,
                    "total_tokens": prompt_tokens + completion_tokens,
                },
            },
        )


class MockMiniMaxServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, handler, token: str = DEFAULT_TOKEN, require_auth: bool = True):
        super().__init__(address, handler)
        self.expected_token = token
        self.require_auth = require_auth


def create_server(host: str = "127.0.0.1", port: int = DEFAULT_PORT, token: str = DEFAULT_TOKEN,
                  require_auth: bool = True) -> MockMiniMaxServer:
    """Create (but do not start) the mock server bound to ``host:port``."""
    return MockMiniMaxServer((host, port), MockMiniMaxHandler, token=token, require_auth=require_auth)


def serve_in_background(host: str = "127.0.0.1", port: int = 0, token: str = DEFAULT_TOKEN,
                        require_auth: bool = True):
    """Start the server on a background thread; returns (server, thread)."""
    server = create_server(host=host, port=port, token=token, require_auth=require_auth)
    thread = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
    thread.start()
    return server, thread


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Mock MiniMax API server")
    parser.add_argument("--host", default=os.environ.get("MOCK_MINIMAX_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("MOCK_MINIMAX_PORT", DEFAULT_PORT)))
    parser.add_argument("--token", default=os.environ.get("MOCK_MINIMAX_TOKEN", DEFAULT_TOKEN))
    parser.add_argument(
        "--no-auth",
        action="store_true",
        default=os.environ.get("MOCK_MINIMAX_REQUIRE_AUTH", "1") in ("0", "false", "FALSE", "no"),
        help="disable the bearer token check",
    )
    args = parser.parse_args(argv)

    server = create_server(args.host, args.port, token=args.token, require_auth=not args.no_auth)
    host, port = server.server_address[0], server.server_address[1]
    print(f"mock minimax listening on http://{host}:{port} (default scenario={DEFAULT_SCENARIO})", flush=True)
    try:
        server.serve_forever(poll_interval=0.2)
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
