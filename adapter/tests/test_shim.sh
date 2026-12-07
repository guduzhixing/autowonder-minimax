#!/usr/bin/env bash
# Automated test suite for adapter/qodercli-shim.sh
# Verifies zero hardcoded author paths, macOS/Linux portability (incl. /bin/bash 3.2),
# symlink resolution, shim.env precedence, secret masking, and backend/provider matrix.

set -euo pipefail

TESTS_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ADAPTER_DIR="$(cd -P "$TESTS_DIR/.." && pwd)"
SHIM="$ADAPTER_DIR/qodercli-shim.sh"
SHIM_ENV_EXAMPLE="$ADAPTER_DIR/shim.env.example"

chmod +x "$SHIM"

TMP_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/aw-shim-test.XXXXXX")"
trap 'rm -rf "$TMP_ROOT"' EXIT

PASS_COUNT=0
assert_ok() {
  local desc="$1"
  PASS_COUNT=$((PASS_COUNT + 1))
  printf '  [PASS] %s\n' "$desc"
}

fail() {
  printf '  [FAIL] %s\n' "$1" >&2
  exit 1
}

# ─── 1. Static hygiene & syntax checks ───────────────────────────────
if grep -En '/home/hatch|127\.0\.0\.1:18990|placeholder-via-proxy' "$SHIM" "$SHIM_ENV_EXAMPLE" >/dev/null 2>&1; then
  fail "found forbidden hardcoded author path or proxy placeholder in adapter files"
fi
assert_ok "zero hardcoded /home/hatch, 127.0.0.1:18990, or placeholder-via-proxy"

bash -n "$SHIM" || fail "bash -n syntax check failed"
if [ -x /bin/bash ]; then
  /bin/bash -n "$SHIM" || fail "/bin/bash -n syntax check failed"
fi
assert_ok "bash syntax checks pass (including system /bin/bash)"

[ -f "$SHIM_ENV_EXAMPLE" ] || fail "adapter/shim.env.example missing"
assert_ok "adapter/shim.env.example exists"

# Helper to run shim in a clean environment (isolating host env vars)
run_clean_shim() {
  local shell_bin="${TEST_SHELL_BIN:-bash}"
  env -i \
    HOME="$TMP_ROOT/home" \
    PATH="/usr/bin:/bin" \
    AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    "$@" \
    "$shell_bin" "$SHIM"
}

mkdir -p "$TMP_ROOT/home" "$TMP_ROOT/logs"

# ─── 2. Version & model-list probes (no API key needed) ──────────────
VER_OUT="$(env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" bash "$SHIM" --version)"
[ "$VER_OUT" = "qodercli 1.1.65" ] || fail "unexpected --version output: $VER_OUT"

CUSTOM_VER="$(env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" AW_SHIM_REPORTED_VERSION="qodercli 1.2.0" bash "$SHIM" -v)"
[ "$CUSTOM_VER" = "qodercli 1.2.0" ] || fail "unexpected custom -v output: $CUSTOM_VER"

MODELS_OUT="$(env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" bash "$SHIM" --list-models)"
printf '%s\n' "$MODELS_OUT" | grep -qx "MiniMax-M4" || fail "MiniMax-M4 missing from --list-models: $MODELS_OUT"
printf '%s\n' "$MODELS_OUT" | grep -qx "MiniMax-M3.1-Flash" || fail "MiniMax-M3.1-Flash missing from --list-models: $MODELS_OUT"
! printf '%s\n' "$MODELS_OUT" | grep -qx "MiniMax-M2.7" || fail "stale MiniMax-M2.7 should not be default in --list-models"
assert_ok "--version and --list-models probes work cleanly without API keys"

# ─── 3. Symlink portability (macOS BSD readlink & Linux) ─────────────
mkdir -p "$TMP_ROOT/bin-links/nested" "$TMP_ROOT/workdir"
ln -s "$SHIM" "$TMP_ROOT/bin-links/qodercli-link"
ln -s "../qodercli-link" "$TMP_ROOT/bin-links/nested/qodercli"

SYMLINK_JSON="$(
  cd "$TMP_ROOT/workdir" && \
  env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    /bin/bash "$TMP_ROOT/bin-links/nested/qodercli" --self-check
)"
python3 - "$SYMLINK_JSON" "$ADAPTER_DIR" <<'PYEOF'
import json, os, sys
data = json.loads(sys.argv[1])
expected_dir = os.path.realpath(sys.argv[2])
assert data["ok"] is True
assert os.path.realpath(data["shimHome"]) == expected_dir, (data["shimHome"], expected_dir)
assert os.path.realpath(data["claudeConfigDir"]) == os.path.join(expected_dir, "claude-config")
PYEOF
assert_ok "chained relative symlink resolves shimHome & claudeConfigDir under /bin/bash"

# ─── 4. Executor x Provider resolution matrix (--self-check & dry-run)
check_matrix_case() {
  local label="$1"
  local expected_backend="$2"
  local expected_provider="$3"
  local expected_proto="$4"
  local expected_url="$5"
  local expected_model="$6"
  shift 6
  local out
  out="$(env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" "$@" bash "$SHIM" --self-check)"
  python3 - "$out" "$expected_backend" "$expected_provider" "$expected_proto" "$expected_url" "$expected_model" <<'PYEOF'
import json, sys
data = json.loads(sys.argv[1])
eb, ep, eproto, eurl, emodel = sys.argv[2:7]
assert data["executorBackend"] == eb, f"backend: {data['executorBackend']} != {eb}"
assert data["modelProvider"] == ep, f"provider: {data['modelProvider']} != {ep}"
assert data["wireProtocol"] == eproto, f"protocol: {data['wireProtocol']} != {eproto}"
assert data["baseUrl"] == eurl, f"baseUrl: {data['baseUrl']} != {eurl}"
assert data["model"] == emodel, f"model: {data['model']} != {emodel}"
if eproto == "anthropic":
    assert data["exportedEnv"]["ANTHROPIC_BASE_URL"] == eurl
    assert data["exportedEnv"]["ANTHROPIC_MODEL"] == emodel
else:
    assert data["exportedEnv"]["OPENAI_BASE_URL"] == eurl
    assert data["exportedEnv"]["OPENAI_MODEL"] == emodel
PYEOF
  assert_ok "matrix: $label"
}

check_matrix_case "default (claude + minimax_cn)" \
  "claude" "minimax_cn" "anthropic" "https://api.minimaxi.com/anthropic" "MiniMax-M4"

check_matrix_case "claude + minimax_global" \
  "claude" "minimax_global" "anthropic" "https://api.minimax.io/anthropic" "MiniMax-M4" \
  AW_EXECUTOR_BACKEND=claude AW_MODEL_PROVIDER=minimax_global

check_matrix_case "claude + anthropic official" \
  "claude" "anthropic" "anthropic" "https://api.anthropic.com" "claude-sonnet-4-5" \
  AW_EXECUTOR_BACKEND=claude AW_MODEL_PROVIDER=anthropic

check_matrix_case "codex + minimax_cn" \
  "codex" "minimax_cn" "openai" "https://api.minimaxi.com/v1" "MiniMax-M4" \
  AW_EXECUTOR_BACKEND=codex AW_MODEL_PROVIDER=minimax_cn

check_matrix_case "codex + minimax_global" \
  "codex" "minimax_global" "openai" "https://api.minimax.io/v1" "MiniMax-M4" \
  AW_EXECUTOR_BACKEND=codex AW_MODEL_PROVIDER=minimax_global

check_matrix_case "codex + openai official" \
  "codex" "openai" "openai" "https://api.openai.com/v1" "gpt-5-codex" \
  AW_EXECUTOR_BACKEND=codex AW_MODEL_PROVIDER=openai

check_matrix_case "opencode + minimax_cn + custom model" \
  "opencode" "minimax_cn" "openai" "https://api.minimaxi.com/v1" "MiniMax-M4-highspeed" \
  AW_EXECUTOR_BACKEND=opencode AW_MODEL_PROVIDER=minimax_cn AW_MODEL=MiniMax-M4-highspeed

check_matrix_case "opencode + custom provider + AW_BASE_URL" \
  "opencode" "custom" "openai" "http://127.0.0.1:18991/v1" "MiniMax-M3.1-Flash" \
  AW_EXECUTOR_BACKEND=opencode AW_MODEL_PROVIDER=custom AW_BASE_URL="http://127.0.0.1:18991/v1" AW_MODEL=MiniMax-M3.1-Flash

check_matrix_case "platform-injected ANTHROPIC_* respected when AW_* unset" \
  "claude" "minimax_cn" "anthropic" "https://api.minimax.io/anthropic" "MiniMax-M3.1-Flash" \
  ANTHROPIC_BASE_URL="https://api.minimax.io/anthropic" ANTHROPIC_MODEL="MiniMax-M3.1-Flash"

# AW_SHIM_DRY_RUN=1 mode without --self-check flag
DRY_OUT="$(env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" AW_SHIM_DRY_RUN=1 bash "$SHIM")"
python3 -c 'import json,sys; d=json.loads(sys.argv[1]); assert d["ok"] is True and d["mode"]=="dry-run"' "$DRY_OUT"
assert_ok "AW_SHIM_DRY_RUN=1 works without live API key"

# ─── 5. shim.env loading, caller override precedence & secret masking ─
TEST_ENV_FILE="$TMP_ROOT/custom-shim.env"
RAW_SECRET="sk-cp-super-secret-token-9876"
cat >"$TEST_ENV_FILE" <<EOF
AW_EXECUTOR_BACKEND=claude
AW_MODEL_PROVIDER=minimax_global
AW_MODEL=MiniMax-M4
MINIMAX_API_KEY=$RAW_SECRET
EOF

ENV_JSON="$(
  env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    AW_SHIM_ENV_FILE="$TEST_ENV_FILE" \
    AW_MODEL="MiniMax-M3.1-Flash" \
    bash "$SHIM" --self-check
)"
python3 - "$ENV_JSON" "$RAW_SECRET" <<'PYEOF'
import json, sys
raw_out, secret = sys.argv[1], sys.argv[2]
assert secret not in raw_out, "raw secret leaked in --self-check output!"
data = json.loads(raw_out)
assert data["envFileLoaded"] is True
assert data["modelProvider"] == "minimax_global", "shim.env provider should apply"
assert data["baseUrl"] == "https://api.minimax.io/anthropic"
assert data["model"] == "MiniMax-M3.1-Flash", "caller env AW_MODEL must override shim.env"
assert data["apiKeyConfigured"] is True
assert data["apiKeySource"] == "MINIMAX_API_KEY"
assert data["apiKeyMasked"] == "sk-c****9876", data["apiKeyMasked"]
PYEOF
if grep -Fq "$RAW_SECRET" "$TMP_ROOT/logs/shim.log" 2>/dev/null; then
  fail "raw secret leaked into shim.log!"
fi
assert_ok "shim.env loads cleanly, caller env wins, and secrets are masked everywhere"

# ─── 6. Negative config & missing-key preflight checks ───────────────
if env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  AW_MODEL_PROVIDER=custom bash "$SHIM" --self-check >/dev/null 2>&1; then
  fail "custom provider without AW_BASE_URL should fail"
fi

if env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  AW_EXECUTOR_BACKEND=invalid_cli bash "$SHIM" --self-check >/dev/null 2>&1; then
  fail "invalid AW_EXECUTOR_BACKEND should fail"
fi

if env -i HOME="$TMP_ROOT/home" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  bash "$SHIM" >/dev/null 2>&1; then
  fail "live execution without API key or proxy should fail fast"
fi
assert_ok "invalid config and missing live API key fail fast with non-zero exit"

# ─── 7. Live subprocess execution with mock binaries ─────────────────
MOCK_BIN="$TMP_ROOT/mock-bin"
MOCK_ACP="$TMP_ROOT/mock-acp/index.js"
CAPTURE_FILE="$TMP_ROOT/captured.json"
mkdir -p "$MOCK_BIN" "$TMP_ROOT/mock-acp"
touch "$MOCK_ACP"

cat >"$MOCK_BIN/node" <<'EOF'
#!/usr/bin/env bash
python3 - "$@" <<'PY'
import json, os, sys
with open(os.environ["TEST_CAPTURE_FILE"], "w", encoding="utf-8") as fh:
    json.dump({
        "bin": "node",
        "argv": sys.argv[1:],
        "ANTHROPIC_BASE_URL": os.environ.get("ANTHROPIC_BASE_URL"),
        "ANTHROPIC_MODEL": os.environ.get("ANTHROPIC_MODEL"),
        "ANTHROPIC_AUTH_TOKEN": os.environ.get("ANTHROPIC_AUTH_TOKEN"),
        "ANTHROPIC_API_KEY": os.environ.get("ANTHROPIC_API_KEY"),
        "CLAUDE_CONFIG_DIR": os.environ.get("CLAUDE_CONFIG_DIR"),
        "CLAUDE_CODE_EXECUTABLE": os.environ.get("CLAUDE_CODE_EXECUTABLE"),
    }, fh)
PY
EOF

cat >"$MOCK_BIN/claude" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF

cat >"$MOCK_BIN/codex" <<'EOF'
#!/usr/bin/env bash
python3 - "$@" <<'PY'
import json, os, sys
with open(os.environ["TEST_CAPTURE_FILE"], "w", encoding="utf-8") as fh:
    json.dump({
        "bin": "codex",
        "argv": sys.argv[1:],
        "OPENAI_BASE_URL": os.environ.get("OPENAI_BASE_URL"),
        "OPENAI_MODEL": os.environ.get("OPENAI_MODEL"),
        "OPENAI_API_KEY": os.environ.get("OPENAI_API_KEY"),
        "MINIMAX_API_KEY": os.environ.get("MINIMAX_API_KEY"),
    }, fh)
PY
EOF

cat >"$MOCK_BIN/opencode" <<'EOF'
#!/usr/bin/env bash
python3 - "$@" <<'PY'
import json, os, sys
with open(os.environ["TEST_CAPTURE_FILE"], "w", encoding="utf-8") as fh:
    json.dump({
        "bin": "opencode",
        "argv": sys.argv[1:],
        "OPENAI_BASE_URL": os.environ.get("OPENAI_BASE_URL"),
        "OPENAI_MODEL": os.environ.get("OPENAI_MODEL"),
        "OPENAI_API_KEY": os.environ.get("OPENAI_API_KEY"),
    }, fh)
PY
EOF

chmod +x "$MOCK_BIN/node" "$MOCK_BIN/claude" "$MOCK_BIN/codex" "$MOCK_BIN/opencode"
MOCK_PATH="$MOCK_BIN:$(dirname "$(command -v python3)"):/usr/bin:/bin"

# Live claude ACP launch
env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  TEST_CAPTURE_FILE="$CAPTURE_FILE" \
  AW_EXECUTOR_BACKEND=claude \
  AW_MODEL_PROVIDER=minimax_cn \
  AW_API_KEY="sk-cp-live-test-key" \
  AW_SHIM_ACP_ENTRY="$MOCK_ACP" \
  bash "$SHIM"
python3 - "$CAPTURE_FILE" "$MOCK_ACP" "$MOCK_BIN/claude" <<'PYEOF'
import json, os, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
assert d["bin"] == "node"
assert d["argv"] == [sys.argv[2]]
assert d["ANTHROPIC_BASE_URL"] == "https://api.minimaxi.com/anthropic"
assert d["ANTHROPIC_MODEL"] == "MiniMax-M4"
assert d["ANTHROPIC_AUTH_TOKEN"] == "sk-cp-live-test-key"
assert d["ANTHROPIC_API_KEY"] is None
assert os.path.realpath(d["CLAUDE_CODE_EXECUTABLE"]) == os.path.realpath(sys.argv[3])
PYEOF
assert_ok "live claude ACP backend launches node + acp entry with clean env"

# Live codex launch
env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  TEST_CAPTURE_FILE="$CAPTURE_FILE" \
  AW_EXECUTOR_BACKEND=codex \
  AW_MODEL_PROVIDER=minimax_global \
  MINIMAX_API_KEY="sk-cp-global-key" \
  bash "$SHIM" exec "fix bug"
python3 - "$CAPTURE_FILE" <<'PYEOF'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
assert d["bin"] == "codex"
assert d["argv"] == ["-m", "MiniMax-M4", "exec", "fix bug"], d["argv"]
assert d["OPENAI_BASE_URL"] == "https://api.minimax.io/v1"
assert d["OPENAI_MODEL"] == "MiniMax-M4"
assert d["OPENAI_API_KEY"] == "sk-cp-global-key"
assert d["MINIMAX_API_KEY"] == "sk-cp-global-key"
PYEOF
assert_ok "live codex backend launches codex CLI with OpenAI/MiniMax env"

# Live opencode launch
env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  TEST_CAPTURE_FILE="$CAPTURE_FILE" \
  AW_EXECUTOR_BACKEND=opencode \
  AW_MODEL_PROVIDER=minimax_cn \
  AW_API_KEY="sk-cp-opencode-key" \
  bash "$SHIM" run "hello"
python3 - "$CAPTURE_FILE" <<'PYEOF'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
assert d["bin"] == "opencode"
assert d["argv"] == ["run", "hello"]
assert d["OPENAI_BASE_URL"] == "https://api.minimaxi.com/v1"
assert d["OPENAI_MODEL"] == "MiniMax-M4"
assert d["OPENAI_API_KEY"] == "sk-cp-opencode-key"
PYEOF
assert_ok "live opencode backend launches opencode CLI cleanly"

# Live custom command launch
CUSTOM_OUT="$(
  env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    AW_EXECUTOR_BACKEND=custom \
    AW_SHIM_CUSTOM_CMD='printf "%s|%s|%s\n" "$ANTHROPIC_BASE_URL" "$ANTHROPIC_MODEL" "$1"' \
    AW_MODEL_PROVIDER=minimax_cn \
    AW_API_KEY="sk-cp-custom-key" \
    bash "$SHIM" "custom-arg"
)"
[ "$CUSTOM_OUT" = "https://api.minimaxi.com/anthropic|MiniMax-M4|custom-arg" ] || fail "unexpected custom output: $CUSTOM_OUT"
assert_ok "live custom backend executes AW_SHIM_CUSTOM_CMD cleanly"

# ─── 8. Optional MiniMax user profile (~/.config/autowonder/minimax.env) ──
PROFILE_HOME="$TMP_ROOT/profile-home"
mkdir -p "$PROFILE_HOME/.config/autowonder"
cat >"$PROFILE_HOME/.config/autowonder/minimax.env" <<EOF
MINIMAX_API_KEY=sk-cp-profile-9999
MINIMAX_MODEL=MiniMax-M3.1-Flash
MINIMAX_ANTHROPIC_BASE_URL=https://api.minimaxi.com/anthropic
EOF

PROFILE_JSON="$(
  env -i HOME="$PROFILE_HOME" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    bash "$SHIM" --self-check
)"
python3 - "$PROFILE_JSON" "$PROFILE_HOME" <<'PYEOF'
import json, os, sys
data = json.loads(sys.argv[1])
home = sys.argv[2]
assert data["minimaxEnvFileLoaded"] is True, "profile file should be auto-sourced"
assert data["minimaxEnvFile"] == os.path.join(home, ".config", "autowonder", "minimax.env")
assert data["apiKeySource"] == "MINIMAX_API_KEY", data["apiKeySource"]
assert data["apiKeyMasked"] == "sk-c****9999", data["apiKeyMasked"]
assert data["model"] == "MiniMax-M3.1-Flash", data["model"]
assert data["baseUrl"] == "https://api.minimaxi.com/anthropic", data["baseUrl"]
PYEOF
assert_ok "MiniMax user profile is auto-sourced when present"

# Explicit process env vars must win over the profile file.
PROFILE_OVERRIDE_JSON="$(
  env -i HOME="$PROFILE_HOME" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    AW_MODEL=MiniMax-M4 \
    MINIMAX_API_KEY=sk-cp-explicit-1111 \
    bash "$SHIM" --self-check
)"
python3 - "$PROFILE_OVERRIDE_JSON" <<'PYEOF'
import json, sys
data = json.loads(sys.argv[1])
assert data["minimaxEnvFileLoaded"] is True
assert data["apiKeyMasked"] == "sk-c****1111", data["apiKeyMasked"]
assert data["model"] == "MiniMax-M4", data["model"]
assert data["smallFastModel"] == "MiniMax-M3.1-Flash", data["smallFastModel"]
PYEOF
assert_ok "explicit env vars override the MiniMax profile file"

# shim.env must win over the profile file as well.
PROFILE_ENV_FILE="$TMP_ROOT/profile-vs-shim.env"
cat >"$PROFILE_ENV_FILE" <<EOF
MINIMAX_MODEL=MiniMax-M4
EOF
PROFILE_VS_ENV_JSON="$(
  env -i HOME="$PROFILE_HOME" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    AW_SHIM_ENV_FILE="$PROFILE_ENV_FILE" \
    bash "$SHIM" --self-check
)"
python3 - "$PROFILE_VS_ENV_JSON" <<'PYEOF'
import json, sys
data = json.loads(sys.argv[1])
assert data["envFileLoaded"] is True
assert data["minimaxEnvFileLoaded"] is True
assert data["model"] == "MiniMax-M4", data["model"]
PYEOF
assert_ok "shim.env wins over the MiniMax profile file"

# A profile file must never override an explicitly configured provider.
PROFILE_PROVIDER_JSON="$(
  env -i HOME="$PROFILE_HOME" PATH="/usr/bin:/bin" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
    AW_MODEL_PROVIDER=minimax_global \
    bash "$SHIM" --self-check
)"
python3 - "$PROFILE_PROVIDER_JSON" <<'PYEOF'
import json, sys
data = json.loads(sys.argv[1])
assert data["modelProvider"] == "minimax_global", data["modelProvider"]
assert data["baseUrl"] == "https://api.minimax.io/anthropic", data["baseUrl"]
PYEOF
assert_ok "explicit AW_MODEL_PROVIDER wins over the MiniMax profile file"

# ─── 9. Isolated Claude CLI settings (a user's ~/.claude/settings.json never wins) ──
cat >"$MOCK_BIN/claude-cli" <<'EOF'
#!/usr/bin/env bash
python3 - "$@" <<'PY'
import json, os, stat, sys
argv = sys.argv[1:]
data = {
    "argv": argv,
    "env": {
        "ANTHROPIC_BASE_URL": os.environ.get("ANTHROPIC_BASE_URL"),
        "ANTHROPIC_MODEL": os.environ.get("ANTHROPIC_MODEL"),
        "ANTHROPIC_AUTH_TOKEN": os.environ.get("ANTHROPIC_AUTH_TOKEN"),
    },
}
if "--settings" in argv:
    settings_path = argv[argv.index("--settings") + 1]
    data["settingsPath"] = settings_path
    data["settingsMode"] = oct(stat.S_IMODE(os.stat(settings_path).st_mode))
    with open(settings_path, encoding="utf-8") as fh:
        data["settings"] = json.load(fh)
with open(os.environ["TEST_CAPTURE_FILE"], "w", encoding="utf-8") as fh:
    json.dump(data, fh)
PY
exit "${MOCK_CLAUDE_EXIT:-0}"
EOF
chmod +x "$MOCK_BIN/claude-cli"

# A pre-existing user settings file points at another vendor (qwen).
mkdir -p "$TMP_ROOT/home/.claude"
cat >"$TMP_ROOT/home/.claude/settings.json" <<'EOF'
{"env": {"ANTHROPIC_BASE_URL": "https://qwen.example/api", "ANTHROPIC_MODEL": "qwen3-max"}}
EOF

CLI_CAPTURE="$TMP_ROOT/claude-cli-capture.json"
env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  TEST_CAPTURE_FILE="$CLI_CAPTURE" \
  AW_EXECUTOR_BACKEND=claude \
  AW_CLAUDE_LAUNCH_MODE=cli \
  AW_MODEL_PROVIDER=minimax_cn \
  AW_API_KEY="sk-cp-cli-7777" \
  AW_SHIM_CLAUDE_BIN="$MOCK_BIN/claude-cli" \
  bash "$SHIM" --print "hello"
CLI_SETTINGS_PATH="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["settingsPath"])' "$CLI_CAPTURE")"
python3 - "$CLI_CAPTURE" <<'PYEOF'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
assert d["argv"][0] == "--settings", d["argv"]
assert d["argv"][2:] == ["--print", "hello"], d["argv"]
assert d["settingsMode"] == "0o600", d["settingsMode"]
env = d["settings"]["env"]
assert d["settings"]["model"] == "MiniMax-M4", d["settings"]["model"]
assert env["ANTHROPIC_BASE_URL"] == "https://api.minimaxi.com/anthropic", env
assert env["ANTHROPIC_MODEL"] == "MiniMax-M4", env
assert env["ANTHROPIC_AUTH_TOKEN"] == "sk-cp-cli-7777", env
assert env["ANTHROPIC_API_KEY"] == "", env
assert env["ANTHROPIC_DEFAULT_HAIKU_MODEL"] == "MiniMax-M3.1-Flash", env
assert "qwen" not in json.dumps(d["settings"]), "user qwen settings leaked into the isolated settings"
assert d["env"]["ANTHROPIC_BASE_URL"] == "https://api.minimaxi.com/anthropic", d["env"]
PYEOF
[ -e "$CLI_SETTINGS_PATH" ] && fail "isolated Claude settings file was not cleaned up"
[ -e "$TMP_ROOT/home/.claude/settings.json" ] || fail "user ~/.claude/settings.json must not be touched"
assert_ok "claude CLI receives an isolated mode-0600 settings file that is cleaned up"

# The Claude CLI exit code must be propagated by the shim.
set +e
env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  TEST_CAPTURE_FILE="$CLI_CAPTURE" \
  MOCK_CLAUDE_EXIT=7 \
  AW_EXECUTOR_BACKEND=claude \
  AW_CLAUDE_LAUNCH_MODE=cli \
  AW_MODEL_PROVIDER=minimax_cn \
  AW_API_KEY="sk-cp-cli-7777" \
  AW_SHIM_CLAUDE_BIN="$MOCK_BIN/claude-cli" \
  bash "$SHIM" --print "hello" >/dev/null 2>&1
CLI_EXIT_CODE=$?
set -e
[ "$CLI_EXIT_CODE" = "7" ] || fail "claude CLI exit code was not propagated (got $CLI_EXIT_CODE)"
assert_ok "claude CLI exit code is propagated by the shim"

# An explicit user-provided --settings flag must win over the shim's own file.
USER_SETTINGS="$TMP_ROOT/user-settings.json"
printf '{"model":"user-model"}\n' >"$USER_SETTINGS"
env -i HOME="$TMP_ROOT/home" PATH="$MOCK_PATH" AW_SHIM_LOG_DIR="$TMP_ROOT/logs" \
  TEST_CAPTURE_FILE="$CLI_CAPTURE" \
  AW_EXECUTOR_BACKEND=claude \
  AW_CLAUDE_LAUNCH_MODE=cli \
  AW_MODEL_PROVIDER=minimax_cn \
  AW_API_KEY="sk-cp-cli-7777" \
  AW_SHIM_CLAUDE_BIN="$MOCK_BIN/claude-cli" \
  bash "$SHIM" --settings "$USER_SETTINGS" --print "hello"
python3 - "$CLI_CAPTURE" "$USER_SETTINGS" <<'PYEOF'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
assert d["argv"].count("--settings") == 1, d["argv"]
assert d["argv"][d["argv"].index("--settings") + 1] == sys.argv[2], d["argv"]
assert d["settings"]["model"] == "user-model", d["settings"]
PYEOF
assert_ok "user-provided --settings is not overridden by the shim"

printf '\nAll %d adapter shim tests passed!\n' "$PASS_COUNT"
