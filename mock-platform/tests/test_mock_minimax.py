#!/usr/bin/env python3
"""Unit tests for mock-platform/mock_minimax.py.

Run with:
  python3 -m unittest discover -s mock-platform/tests -p "test_*.py"
"""
import json
import os
import sys
import unittest
import urllib.error
import urllib.request

MOCK_PLATFORM_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if MOCK_PLATFORM_DIR not in sys.path:
    sys.path.insert(0, MOCK_PLATFORM_DIR)

import mock_minimax  # noqa: E402  (path bootstrap above)

TOKEN = "sk-cp-mock-test-token"


class MockMiniMaxTestCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server, cls.thread = mock_minimax.serve_in_background(
            host="127.0.0.1", port=0, token=TOKEN, require_auth=True
        )
        cls.host, cls.port = cls.server.server_address[0], cls.server.server_address[1]
        cls.base_url = f"http://{cls.host}:{cls.port}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=5)

    # ─── helpers ─────────────────────────────────────────────────────
    def request(self, method, path, body=None, headers=None, token=TOKEN):
        url = self.base_url + path
        data = None
        request_headers = dict(headers or {})
        if token is not None:
            request_headers.setdefault("Authorization", "Bearer " + token)
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            request_headers.setdefault("Content-Type", "application/json")
        req = urllib.request.Request(url, data=data, headers=request_headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=10) as response:
                raw = response.read().decode("utf-8")
                return response.status, json.loads(raw) if raw else {}
        except urllib.error.HTTPError as error:
            raw = error.read().decode("utf-8")
            return error.code, json.loads(raw) if raw else {}

    # ─── health & discovery ──────────────────────────────────────────
    def test_health_reports_ok_and_scenarios(self):
        status, payload = self.request("GET", "/health")
        self.assertEqual(status, 200)
        self.assertEqual(payload["status"], "ok")
        self.assertEqual(payload["default_scenario"], "scale_live_percent")
        for scenario in mock_minimax.SCENARIOS:
            self.assertIn(scenario, payload["scenarios"])

    def test_models_catalogue_lists_minimax_models(self):
        status, payload = self.request("GET", "/v1/models")
        self.assertEqual(status, 200)
        ids = [entry["id"] for entry in payload["data"]]
        self.assertIn("MiniMax-M4", ids)
        self.assertIn("MiniMax-M3.1-Flash", ids)

    # ─── remains endpoint ────────────────────────────────────────────
    def test_remains_default_scenario_replays_live_payload(self):
        status, payload = self.request("GET", mock_minimax.REMAINS_PATH)
        self.assertEqual(status, 200)
        self.assertEqual(payload["base_resp"]["status_code"], 0)

        self.assertEqual(len(payload["model_remains"]), 1)
        entry = payload["model_remains"][0]
        self.assertEqual(entry["model_name"], "general")
        self.assertEqual(entry["current_interval_total_count"], 0)
        self.assertEqual(entry["current_interval_usage_count"], 0)
        self.assertEqual(entry["current_interval_status"], 3)
        self.assertEqual(entry["current_interval_remaining_percent"], 100)
        self.assertEqual(entry["current_weekly_total_count"], 0)
        self.assertEqual(entry["current_weekly_usage_count"], 0)
        self.assertEqual(entry["current_weekly_status"], 1)
        self.assertEqual(entry["current_weekly_remaining_percent"], 99)
        self.assertIsInstance(entry["remains_time"], int)
        self.assertIsInstance(entry["weekly_remains_time"], int)
        self.assertIsInstance(entry["start_time"], int)
        self.assertIsInstance(entry["end_time"], int)
        self.assertGreater(entry["end_time"], entry["start_time"])

    def test_remains_requires_bearer_token(self):
        status, payload = self.request("GET", mock_minimax.REMAINS_PATH, token=None)
        self.assertEqual(status, 401)
        self.assertEqual(payload["base_resp"]["status_code"], 1008)

    def test_remains_rejects_wrong_token(self):
        status, payload = self.request("GET", mock_minimax.REMAINS_PATH, token="sk-cp-wrong-token")
        self.assertEqual(status, 401)
        self.assertEqual(payload["base_resp"]["status_code"], 1008)

    def test_remains_scenario_from_query_parameter(self):
        status, payload = self.request(
            "GET", mock_minimax.REMAINS_PATH + "?scenario=scale_high_usage"
        )
        self.assertEqual(status, 200)
        entry = payload["model_remains"][0]
        self.assertEqual(entry["current_interval_remaining_percent"], 5)

    def test_remains_scenario_from_header(self):
        status, payload = self.request(
            "GET",
            mock_minimax.REMAINS_PATH,
            headers={"X-Mock-Scenario": "scale_weekly_exhausted"},
        )
        self.assertEqual(status, 200)
        entry = payload["model_remains"][0]
        self.assertEqual(entry["current_weekly_status"], 2)
        self.assertEqual(entry["current_weekly_remaining_percent"], 0)

    def test_remains_query_parameter_wins_over_header(self):
        status, payload = self.request(
            "GET",
            mock_minimax.REMAINS_PATH + "?scenario=scale_count_based",
            headers={"X-Mock-Scenario": "scale_high_usage"},
        )
        self.assertEqual(status, 200)
        entry = payload["model_remains"][0]
        self.assertEqual(entry["current_interval_total_count"], 4500)
        self.assertEqual(entry["current_interval_usage_count"], 900)

    def test_remains_rejects_unknown_scenario(self):
        status, payload = self.request("GET", mock_minimax.REMAINS_PATH + "?scenario=nope")
        self.assertEqual(status, 400)
        self.assertEqual(payload["error"]["type"], "invalid_request_error")
        self.assertIn("scale_live_percent", payload["error"]["scenarios"])

    def test_cookie_required_scenario(self):
        status, payload = self.request(
            "GET", mock_minimax.REMAINS_PATH + "?scenario=cookie_required_1004"
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["base_resp"]["status_code"], 1004)

    def test_unauthorized_scenario(self):
        status, payload = self.request(
            "GET", mock_minimax.REMAINS_PATH + "?scenario=unauthorized_1008"
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["base_resp"]["status_code"], 1008)

    def test_rate_limited_scenario(self):
        status, payload = self.request(
            "GET", mock_minimax.REMAINS_PATH + "?scenario=rate_limited_429"
        )
        self.assertEqual(status, 429)
        self.assertNotEqual(payload["base_resp"]["status_code"], 0)

    # ─── chat endpoints ──────────────────────────────────────────────
    def test_anthropic_messages_returns_mock_response_with_usage(self):
        status, payload = self.request(
            "POST",
            mock_minimax.ANTHROPIC_MESSAGES_PATH,
            body={
                "model": "MiniMax-M4",
                "max_tokens": 128,
                "messages": [{"role": "user", "content": "hello minimax"}],
            },
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["type"], "message")
        self.assertEqual(payload["model"], "MiniMax-M4")
        self.assertEqual(payload["content"][0]["type"], "text")
        self.assertIn("MiniMax-M4", payload["content"][0]["text"])
        self.assertGreater(payload["usage"]["input_tokens"], 0)
        self.assertGreater(payload["usage"]["output_tokens"], 0)
        self.assertEqual(
            payload["usage"]["total_tokens"],
            payload["usage"]["input_tokens"] + payload["usage"]["output_tokens"],
        )

    def test_anthropic_messages_echoes_secondary_model(self):
        status, payload = self.request(
            "POST",
            mock_minimax.ANTHROPIC_MESSAGES_PATH,
            body={"model": "MiniMax-M3.1-Flash", "messages": [{"role": "user", "content": "hi"}]},
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["model"], "MiniMax-M3.1-Flash")

    def test_chat_completions_returns_mock_response_with_usage(self):
        status, payload = self.request(
            "POST",
            mock_minimax.OPENAI_CHAT_PATH,
            body={"model": "MiniMax-M4", "messages": [{"role": "user", "content": "hello"}]},
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["object"], "chat.completion")
        self.assertEqual(payload["model"], "MiniMax-M4")
        choice = payload["choices"][0]
        self.assertEqual(choice["message"]["role"], "assistant")
        self.assertIn("MiniMax-M4", choice["message"]["content"])
        self.assertGreater(payload["usage"]["prompt_tokens"], 0)
        self.assertGreater(payload["usage"]["completion_tokens"], 0)
        self.assertEqual(
            payload["usage"]["total_tokens"],
            payload["usage"]["prompt_tokens"] + payload["usage"]["completion_tokens"],
        )

    def test_chat_completions_rejects_missing_token(self):
        status, payload = self.request(
            "POST",
            mock_minimax.OPENAI_CHAT_PATH,
            body={"model": "MiniMax-M4", "messages": []},
            token=None,
        )
        self.assertEqual(status, 401)
        self.assertEqual(payload["base_resp"]["status_code"], 1008)

    def test_unknown_path_returns_404(self):
        status, payload = self.request("GET", "/nope")
        self.assertEqual(status, 404)
        self.assertEqual(payload["error"]["type"], "not_found")


if __name__ == "__main__":
    unittest.main()
