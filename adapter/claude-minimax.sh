#!/usr/bin/env bash
set -euo pipefail

MINIMAX_ENV_FILE="${MINIMAX_ENV_FILE:-$HOME/.config/autowonder/minimax.env}"
if [[ -f "$MINIMAX_ENV_FILE" ]]; then
  set -a
  # shellcheck disable=SC1090
  source "$MINIMAX_ENV_FILE"
  set +a
fi

if [[ -z "${MINIMAX_API_KEY:-}" ]]; then
  echo "Error: MINIMAX_API_KEY is not set (expected in $MINIMAX_ENV_FILE)" >&2
  exit 1
fi

BASE_URL="${MINIMAX_ANTHROPIC_BASE_URL:-https://api.minimaxi.com/anthropic}"
MODEL="${MINIMAX_MODEL:-MiniMax-M4}"
OPUS_MODEL="${MINIMAX_OPUS_MODEL:-$MODEL}"
SONNET_MODEL="${MINIMAX_SONNET_MODEL:-$MODEL}"
HAIKU_MODEL="${MINIMAX_HAIKU_MODEL:-MiniMax-M3.1-Flash}"
FAST_MODEL="${MINIMAX_FAST_MODEL:-MiniMax-M3.1-Flash}"
TIMEOUT_MS="${API_TIMEOUT_MS:-3000000}"

TMP_SETTINGS="$(mktemp -t claude-minimax-settings.XXXXXX.json)"
chmod 600 "$TMP_SETTINGS"
trap 'rm -f "$TMP_SETTINGS"' EXIT

python3 - "$TMP_SETTINGS" "$BASE_URL" "$MODEL" "$OPUS_MODEL" "$SONNET_MODEL" "$HAIKU_MODEL" "$FAST_MODEL" "$TIMEOUT_MS" <<'PY'
import json, os, sys
out, base_url, model, opus, sonnet, haiku, fast, timeout_ms = sys.argv[1:]
data = {
    "model": model,
    "env": {
        "ANTHROPIC_BASE_URL": base_url,
        "ANTHROPIC_AUTH_TOKEN": os.environ["MINIMAX_API_KEY"],
        "ANTHROPIC_API_KEY": "",
        "ANTHROPIC_MODEL": model,
        "ANTHROPIC_DEFAULT_OPUS_MODEL": opus,
        "ANTHROPIC_DEFAULT_SONNET_MODEL": sonnet,
        "ANTHROPIC_DEFAULT_HAIKU_MODEL": haiku,
        "ANTHROPIC_SMALL_FAST_MODEL": fast,
        "API_TIMEOUT_MS": timeout_ms,
        "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC": "1",
    },
}
with open(out, "w", encoding="utf-8") as f:
    json.dump(data, f)
PY

CLAUDE_BIN="${CLAUDE_BIN:-$(command -v claude || echo /opt/homebrew/bin/claude)}"
"$CLAUDE_BIN" --settings "$TMP_SETTINGS" --model "$MODEL" "$@"
