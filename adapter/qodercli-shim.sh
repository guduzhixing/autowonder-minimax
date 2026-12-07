#!/usr/bin/env bash
# qodercli-shim.sh — Portable executor & model-provider adapter shim for AutoWonder.
#
# Bridges AutoWonder's Qoder ACP runtime protocol (or direct CLI invocation) to
# configurable coding executors (Claude Code ACP/CLI, Codex CLI, OpenCode, or custom)
# and model providers (MiniMax M Plan Scale CN/Global, Anthropic, OpenAI, Custom).
#
# Compatible with macOS (Bash 3.2+) and Linux (Bash 4+/5+). Zero hardcoded user paths.

set -uo pipefail

resolve_script_dir() {
  local src="${BASH_SOURCE[0]}"
  local dir=""
  while [ -L "$src" ]; do
    dir="$(cd -P "$(dirname "$src")" >/dev/null 2>&1 && pwd)" || return 1
    src="$(readlink "$src")" || return 1
    case "$src" in
      /*) ;;
      *) src="$dir/$src" ;;
    esac
  done
  cd -P "$(dirname "$src")" >/dev/null 2>&1 && pwd
}

to_lower() {
  printf '%s' "$1" | tr '[:upper:]' '[:lower:]'
}

json_escape() {
  local s="${1-}"
  s="${s//\\/\\\\}"
  s="${s//\"/\\\"}"
  s="${s//$'\n'/\\n}"
  s="${s//$'\r'/\\r}"
  s="${s//$'\t'/\\t}"
  printf '%s' "$s"
}

mask_secret() {
  local secret="${1-}"
  local len="${#secret}"
  if [ "$len" -eq 0 ]; then
    printf ''
  elif [ "$len" -le 8 ]; then
    printf '********'
  else
    local prefix="${secret:0:4}"
    local suffix="${secret:$((len - 4)):4}"
    printf '%s****%s' "$prefix" "$suffix"
  fi
}

die_config() {
  printf 'qodercli-shim error: %s\n' "$1" >&2
  exit "${2:-2}"
}

SCRIPT_DIR="$(resolve_script_dir)" || die_config "failed to resolve script directory" 2
AW_SHIM_HOME="${AW_SHIM_HOME:-$SCRIPT_DIR}"
ENV_FILE="${AW_SHIM_ENV_FILE:-$AW_SHIM_HOME/shim.env}"
ENV_FILE_LOADED="false"

# Snapshot caller-supplied environment variables so explicit process env overrides
# take precedence over values defined in shim.env.
PRESERVE_VARS=(
  AW_EXECUTOR_BACKEND AW_SHIM_TARGET AW_SHIM_CUSTOM_CMD
  AW_MODEL_PROVIDER AW_WIRE_PROTOCOL AW_AUTH_MODE
  AW_MODEL AW_MODEL_SMALL_FAST AW_MODEL_LIST
  AW_BASE_URL AW_MODEL_BASE_URL AW_SHIM_PROXY_URL
  AW_API_KEY AW_MODEL_API_KEY
  AW_SHIM_LOG_DIR AW_SHIM_REPORTED_VERSION AW_EXTRA_PATH
  AW_SHIM_NODE_BIN AW_SHIM_CLAUDE_BIN AW_SHIM_CODEX_BIN AW_SHIM_OPENCODE_BIN
  AW_SHIM_ACP_ENTRY AW_SHIM_CODEX_ACP_ENTRY AW_SHIM_CLAUDE_CONFIG_DIR
  AW_CLAUDE_LAUNCH_MODE AW_SHIM_DRY_RUN
  ANTHROPIC_BASE_URL ANTHROPIC_MODEL ANTHROPIC_SMALL_FAST_MODEL
  ANTHROPIC_AUTH_TOKEN ANTHROPIC_API_KEY
  MINIMAX_API_KEY OPENAI_API_KEY OPENAI_BASE_URL OPENAI_MODEL
  MINIMAX_ANTHROPIC_BASE_URL MINIMAX_OPENAI_BASE_URL MINIMAX_BASE_URL
  MINIMAX_MODEL MINIMAX_SMALL_FAST_MODEL
  CLAUDE_CONFIG_DIR CLAUDE_CODE_EXECUTABLE
)

for _var in "${PRESERVE_VARS[@]}"; do
  if [ "${!_var+x}" = "x" ]; then
    eval "_HAS_CALLER_${_var}=1"
    eval "_VAL_CALLER_${_var}=\"\${!_var}\""
  else
    eval "_HAS_CALLER_${_var}=0"
  fi
done

if [ -f "$ENV_FILE" ]; then
  if [ ! -r "$ENV_FILE" ]; then
    die_config "env file exists but is not readable: $ENV_FILE" 2
  fi
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE" || die_config "failed to source env file: $ENV_FILE" 2
  set +a
  ENV_FILE_LOADED="true"
fi

for _var in "${PRESERVE_VARS[@]}"; do
  eval "_has=\$_HAS_CALLER_${_var}"
  if [ "$_has" = "1" ]; then
    eval "export ${_var}=\"\$_VAL_CALLER_${_var}\""
  fi
done

# ─── Optional user-level MiniMax profile (~/.config/autowonder/minimax.env) ──
# Lowest precedence: explicit process env vars and shim.env always win.
MINIMAX_ENV_FILE="${AW_MINIMAX_ENV_FILE:-${HOME:-}/.config/autowonder/minimax.env}"
MINIMAX_ENV_FILE_LOADED="false"
if [ -n "${HOME:-}" ] && [ -f "$MINIMAX_ENV_FILE" ]; then
  if [ ! -r "$MINIMAX_ENV_FILE" ]; then
    die_config "minimax env file exists but is not readable: $MINIMAX_ENV_FILE" 2
  fi
  # Snapshot every preserved variable so the profile file can only fill gaps.
  for _var in "${PRESERVE_VARS[@]}"; do
    eval "_MINIMAX_HAS_${_var}=0"
    if [ -n "${!_var:-}" ]; then
      eval "_MINIMAX_HAS_${_var}=1"
      eval "_MINIMAX_VAL_${_var}=\"\${!_var}\""
    fi
  done
  set -a
  # shellcheck disable=SC1090
  . "$MINIMAX_ENV_FILE" || die_config "failed to source minimax env file: $MINIMAX_ENV_FILE" 2
  set +a
  for _var in "${PRESERVE_VARS[@]}"; do
    eval "_has=\$_MINIMAX_HAS_${_var}"
    if [ "$_has" = "1" ]; then
      eval "export ${_var}=\"\$_MINIMAX_VAL_${_var}\""
    fi
  done
  MINIMAX_ENV_FILE_LOADED="true"
fi

# Track whether AW_MODEL_PROVIDER was explicitly configured (via caller env or shim.env)
HAS_EXPLICIT_PROVIDER=0
if [ -n "${AW_MODEL_PROVIDER:-}" ]; then
  HAS_EXPLICIT_PROVIDER=1
fi

if [ -n "${AW_EXTRA_PATH:-}" ]; then
  export PATH="${AW_EXTRA_PATH}${PATH:+:$PATH}"
fi

# ─── Logging (zero secrets logged) ───────────────────────────────────
LOG_DIR="${AW_SHIM_LOG_DIR:-${XDG_STATE_HOME:-${HOME:-/tmp}/.local/state}/autowonder-shim}"
LOG_FILE="$LOG_DIR/shim.log"
mkdir -p "$LOG_DIR" 2>/dev/null || :

TIMESTAMP="$(date '+%Y-%m-%dT%H:%M:%S%z' 2>/dev/null || printf 'unknown')"
ARGV_LOG="$(printf '%q' "$0")"
for _arg in "$@"; do
  ARGV_LOG="$ARGV_LOG $(printf '%q' "$_arg")"
done
CWD_LOG="$(printf '%q' "$PWD")"
printf '%s argv=%s cwd=%s\n' "$TIMESTAMP" "$ARGV_LOG" "$CWD_LOG" 2>/dev/null >>"$LOG_FILE" || :

# ─── Parse shim inspection flags ─────────────────────────────────────
REPORTED_VERSION="${AW_SHIM_REPORTED_VERSION:-qodercli 1.1.65}"
SELF_CHECK=0
WANT_VERSION=0
WANT_LIST_MODELS=0

for _arg in "$@"; do
  case "$_arg" in
    --self-check)
      SELF_CHECK=1
      ;;
    --version|-v|version)
      WANT_VERSION=1
      ;;
    --list-models)
      WANT_LIST_MODELS=1
      ;;
  esac
done

if [ "$WANT_VERSION" -eq 1 ] && [ "$SELF_CHECK" -eq 0 ]; then
  printf '%s\n' "$REPORTED_VERSION"
  exit 0
fi

# ─── Resolve executor backend ────────────────────────────────────────
RAW_BACKEND="${AW_EXECUTOR_BACKEND:-}"
if [ -z "$RAW_BACKEND" ] && [ -n "${AW_SHIM_TARGET:-}" ]; then
  RAW_BACKEND="$AW_SHIM_TARGET"
fi
RAW_BACKEND="$(to_lower "${RAW_BACKEND:-claude}")"

CLAUDE_LAUNCH_MODE="$(to_lower "${AW_CLAUDE_LAUNCH_MODE:-acp}")"
case "$RAW_BACKEND" in
  claude-acp)
    EXECUTOR_BACKEND="claude"
    CLAUDE_LAUNCH_MODE="acp"
    ;;
  claude)
    EXECUTOR_BACKEND="claude"
    ;;
  codex|codex-cli)
    EXECUTOR_BACKEND="codex"
    ;;
  opencode)
    EXECUTOR_BACKEND="opencode"
    ;;
  custom)
    EXECUTOR_BACKEND="custom"
    ;;
  *)
    die_config "unsupported AW_EXECUTOR_BACKEND '${RAW_BACKEND}' (expected: claude, codex, opencode, custom)" 2
    ;;
esac

# ─── Resolve model provider & wire protocol ──────────────────────────
MODEL_PROVIDER="$(to_lower "${AW_MODEL_PROVIDER:-minimax_cn}")"
case "$MODEL_PROVIDER" in
  minimax_cn|minimax_global|anthropic|openai|custom) ;;
  *)
    die_config "unsupported AW_MODEL_PROVIDER '${MODEL_PROVIDER}' (expected: minimax_cn, minimax_global, anthropic, openai, custom)" 2
    ;;
esac

if [ -n "${AW_WIRE_PROTOCOL:-}" ]; then
  WIRE_PROTOCOL="$(to_lower "$AW_WIRE_PROTOCOL")"
  case "$WIRE_PROTOCOL" in
    anthropic|openai) ;;
    *)
      die_config "unsupported AW_WIRE_PROTOCOL '${WIRE_PROTOCOL}' (expected: anthropic, openai)" 2
      ;;
  esac
  if [ "$MODEL_PROVIDER" = "anthropic" ] && [ "$WIRE_PROTOCOL" != "anthropic" ]; then
    die_config "AW_MODEL_PROVIDER=anthropic requires AW_WIRE_PROTOCOL=anthropic" 2
  fi
  if [ "$MODEL_PROVIDER" = "openai" ] && [ "$WIRE_PROTOCOL" != "openai" ]; then
    die_config "AW_MODEL_PROVIDER=openai requires AW_WIRE_PROTOCOL=openai" 2
  fi
else
  case "$MODEL_PROVIDER" in
    anthropic)
      WIRE_PROTOCOL="anthropic"
      ;;
    openai)
      WIRE_PROTOCOL="openai"
      ;;
    *)
      case "$EXECUTOR_BACKEND" in
        codex|opencode)
          WIRE_PROTOCOL="openai"
          ;;
        *)
          WIRE_PROTOCOL="anthropic"
          ;;
      esac
      ;;
  esac
fi

# ─── Provider presets (Base URL & Default Model) ─────────────────────
PRESET_BASE_URL=""
PRESET_MODEL="MiniMax-M4"
PRESET_MODEL_LIST="MiniMax-M4,MiniMax-M3.1-Flash"
PRESET_SMALL_FAST_MODEL=""

case "$MODEL_PROVIDER" in
  minimax_cn)
    if [ "$WIRE_PROTOCOL" = "openai" ]; then
      PRESET_BASE_URL="https://api.minimaxi.com/v1"
    else
      PRESET_BASE_URL="https://api.minimaxi.com/anthropic"
    fi
    PRESET_MODEL="MiniMax-M4"
    PRESET_SMALL_FAST_MODEL="MiniMax-M3.1-Flash"
    ;;
  minimax_global)
    if [ "$WIRE_PROTOCOL" = "openai" ]; then
      PRESET_BASE_URL="https://api.minimax.io/v1"
    else
      PRESET_BASE_URL="https://api.minimax.io/anthropic"
    fi
    PRESET_MODEL="MiniMax-M4"
    PRESET_SMALL_FAST_MODEL="MiniMax-M3.1-Flash"
    ;;
  anthropic)
    PRESET_BASE_URL="https://api.anthropic.com"
    PRESET_MODEL="claude-sonnet-4-5"
    PRESET_MODEL_LIST="claude-sonnet-4-5,claude-opus-4-1,claude-haiku-4-5"
    PRESET_SMALL_FAST_MODEL="claude-haiku-4-5"
    ;;
  openai)
    PRESET_BASE_URL="https://api.openai.com/v1"
    PRESET_MODEL="gpt-5-codex"
    PRESET_MODEL_LIST="gpt-5-codex,gpt-5,gpt-5-mini"
    PRESET_SMALL_FAST_MODEL="gpt-5-mini"
    ;;
  custom)
    PRESET_BASE_URL=""
    PRESET_MODEL="MiniMax-M4"
    PRESET_MODEL_LIST=""
    PRESET_SMALL_FAST_MODEL=""
    ;;
esac

# Effective Base URL precedence:
#   1. Explicit AW_BASE_URL / AW_MODEL_BASE_URL / AW_SHIM_PROXY_URL
#   2. Explicit AW_MODEL_PROVIDER preset (when provider != custom)
#   3. Already-exported platform ANTHROPIC_BASE_URL / OPENAI_BASE_URL
#   4. MiniMax profile endpoint (~/.config/autowonder/minimax.env)
#   5. Default provider preset
EXPLICIT_AW_URL="${AW_BASE_URL:-${AW_MODEL_BASE_URL:-${AW_SHIM_PROXY_URL:-}}}"
PROFILE_BASE_URL=""
if [ "$WIRE_PROTOCOL" = "openai" ]; then
  PROFILE_BASE_URL="${MINIMAX_OPENAI_BASE_URL:-${MINIMAX_BASE_URL:-}}"
else
  PROFILE_BASE_URL="${MINIMAX_ANTHROPIC_BASE_URL:-${MINIMAX_BASE_URL:-}}"
fi
if [ -n "$EXPLICIT_AW_URL" ]; then
  EFFECTIVE_BASE_URL="$EXPLICIT_AW_URL"
elif [ "$MODEL_PROVIDER" = "custom" ]; then
  if [ "$WIRE_PROTOCOL" = "openai" ]; then
    EFFECTIVE_BASE_URL="${OPENAI_BASE_URL:-${ANTHROPIC_BASE_URL:-}}"
  else
    EFFECTIVE_BASE_URL="${ANTHROPIC_BASE_URL:-${OPENAI_BASE_URL:-}}"
  fi
  if [ -z "$EFFECTIVE_BASE_URL" ]; then
    die_config "AW_MODEL_PROVIDER=custom requires AW_BASE_URL (or AW_MODEL_BASE_URL / ANTHROPIC_BASE_URL / OPENAI_BASE_URL)" 2
  fi
elif [ "$HAS_EXPLICIT_PROVIDER" -eq 1 ]; then
  EFFECTIVE_BASE_URL="$PRESET_BASE_URL"
elif [ "$WIRE_PROTOCOL" = "openai" ] && [ -n "${OPENAI_BASE_URL:-}" ]; then
  EFFECTIVE_BASE_URL="$OPENAI_BASE_URL"
elif [ "$WIRE_PROTOCOL" = "anthropic" ] && [ -n "${ANTHROPIC_BASE_URL:-}" ]; then
  EFFECTIVE_BASE_URL="$ANTHROPIC_BASE_URL"
elif [ -n "$PROFILE_BASE_URL" ]; then
  EFFECTIVE_BASE_URL="$PROFILE_BASE_URL"
else
  EFFECTIVE_BASE_URL="$PRESET_BASE_URL"
fi

# Effective Model precedence:
#   1. Explicit AW_MODEL
#   2. Platform-exported ANTHROPIC_MODEL / OPENAI_MODEL (unless explicit provider changed family)
#   3. Provider preset default model
if [ -n "${AW_MODEL:-}" ]; then
  EFFECTIVE_MODEL="$AW_MODEL"
elif [ -n "${MINIMAX_MODEL:-}" ]; then
  EFFECTIVE_MODEL="$MINIMAX_MODEL"
elif [ "$WIRE_PROTOCOL" = "anthropic" ] && [ -n "${ANTHROPIC_MODEL:-}" ] && [ "$HAS_EXPLICIT_PROVIDER" -eq 0 ]; then
  EFFECTIVE_MODEL="$ANTHROPIC_MODEL"
elif [ "$WIRE_PROTOCOL" = "openai" ] && [ -n "${OPENAI_MODEL:-}" ] && [ "$HAS_EXPLICIT_PROVIDER" -eq 0 ]; then
  EFFECTIVE_MODEL="$OPENAI_MODEL"
else
  EFFECTIVE_MODEL="$PRESET_MODEL"
fi

if [ -n "${AW_MODEL_SMALL_FAST:-}" ]; then
  SMALL_FAST_MODEL="$AW_MODEL_SMALL_FAST"
elif [ -n "${MINIMAX_SMALL_FAST_MODEL:-}" ]; then
  SMALL_FAST_MODEL="$MINIMAX_SMALL_FAST_MODEL"
elif [ -n "$PRESET_SMALL_FAST_MODEL" ]; then
  # MiniMax keeps a dedicated secondary model (MiniMax-M3.1-Flash) for the
  # small/fast slots even when the primary model is overridden explicitly.
  SMALL_FAST_MODEL="$PRESET_SMALL_FAST_MODEL"
elif [ -n "${AW_MODEL:-}" ]; then
  SMALL_FAST_MODEL="$EFFECTIVE_MODEL"
elif [ -n "${ANTHROPIC_SMALL_FAST_MODEL:-}" ] && [ "$HAS_EXPLICIT_PROVIDER" -eq 0 ]; then
  SMALL_FAST_MODEL="$ANTHROPIC_SMALL_FAST_MODEL"
else
  SMALL_FAST_MODEL="$EFFECTIVE_MODEL"
fi

if [ "$WANT_LIST_MODELS" -eq 1 ] && [ "$SELF_CHECK" -eq 0 ]; then
  MODEL_LIST_RAW="${AW_MODEL_LIST:-}"
  if [ -z "$MODEL_LIST_RAW" ]; then
    if [ -n "${AW_MODEL:-}" ] || [ -z "$PRESET_MODEL_LIST" ]; then
      MODEL_LIST_RAW="$EFFECTIVE_MODEL"
    else
      MODEL_LIST_RAW="$PRESET_MODEL_LIST"
    fi
  fi
  OLD_IFS="$IFS"
  IFS=','
  for _m in $MODEL_LIST_RAW; do
    _trimmed="$(printf '%s' "$_m" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
    [ -n "$_trimmed" ] && printf '%s\n' "$_trimmed"
  done
  IFS="$OLD_IFS"
  exit 0
fi

# ─── Resolve API credentials (zero hardcoded tokens) ─────────────────
EFFECTIVE_API_KEY=""
API_KEY_SOURCE="NONE"

if [ -n "${AW_API_KEY:-}" ]; then
  EFFECTIVE_API_KEY="$AW_API_KEY"
  API_KEY_SOURCE="AW_API_KEY"
elif [ -n "${AW_MODEL_API_KEY:-}" ]; then
  EFFECTIVE_API_KEY="$AW_MODEL_API_KEY"
  API_KEY_SOURCE="AW_MODEL_API_KEY"
elif [ "$WIRE_PROTOCOL" = "anthropic" ]; then
  if [ -n "${ANTHROPIC_AUTH_TOKEN:-}" ]; then
    EFFECTIVE_API_KEY="$ANTHROPIC_AUTH_TOKEN"
    API_KEY_SOURCE="ANTHROPIC_AUTH_TOKEN"
  elif [ -n "${ANTHROPIC_API_KEY:-}" ]; then
    EFFECTIVE_API_KEY="$ANTHROPIC_API_KEY"
    API_KEY_SOURCE="ANTHROPIC_API_KEY"
  elif [ -n "${MINIMAX_API_KEY:-}" ]; then
    EFFECTIVE_API_KEY="$MINIMAX_API_KEY"
    API_KEY_SOURCE="MINIMAX_API_KEY"
  elif [ -n "${OPENAI_API_KEY:-}" ]; then
    EFFECTIVE_API_KEY="$OPENAI_API_KEY"
    API_KEY_SOURCE="OPENAI_API_KEY"
  fi
else
  if [ -n "${OPENAI_API_KEY:-}" ]; then
    EFFECTIVE_API_KEY="$OPENAI_API_KEY"
    API_KEY_SOURCE="OPENAI_API_KEY"
  elif [ -n "${MINIMAX_API_KEY:-}" ]; then
    EFFECTIVE_API_KEY="$MINIMAX_API_KEY"
    API_KEY_SOURCE="MINIMAX_API_KEY"
  elif [ -n "${ANTHROPIC_AUTH_TOKEN:-}" ]; then
    EFFECTIVE_API_KEY="$ANTHROPIC_AUTH_TOKEN"
    API_KEY_SOURCE="ANTHROPIC_AUTH_TOKEN"
  elif [ -n "${ANTHROPIC_API_KEY:-}" ]; then
    EFFECTIVE_API_KEY="$ANTHROPIC_API_KEY"
    API_KEY_SOURCE="ANTHROPIC_API_KEY"
  fi
fi

if [ -n "${AW_AUTH_MODE:-}" ]; then
  AUTH_MODE="$(to_lower "$AW_AUTH_MODE")"
  case "$AUTH_MODE" in
    auth_token|api_key) ;;
    *)
      die_config "unsupported AW_AUTH_MODE '${AUTH_MODE}' (expected: auth_token, api_key)" 2
      ;;
  esac
elif [ "$MODEL_PROVIDER" = "anthropic" ] || [ "$MODEL_PROVIDER" = "openai" ]; then
  AUTH_MODE="api_key"
else
  AUTH_MODE="auth_token"
fi

# ─── Locate runtime binaries ─────────────────────────────────────────
NODE_BIN="${AW_SHIM_NODE_BIN:-$(command -v node 2>/dev/null || true)}"
CLAUDE_BIN="${AW_SHIM_CLAUDE_BIN:-${CLAUDE_CODE_EXECUTABLE:-$(command -v claude 2>/dev/null || true)}}"
CODEX_BIN="${AW_SHIM_CODEX_BIN:-$(command -v codex 2>/dev/null || true)}"
OPENCODE_BIN="${AW_SHIM_OPENCODE_BIN:-$(command -v opencode 2>/dev/null || true)}"
ACP_ENTRY="${AW_SHIM_ACP_ENTRY:-$AW_SHIM_HOME/node_modules/@zed-industries/claude-code-acp/dist/index.js}"
CLAUDE_CFG_DIR="${AW_SHIM_CLAUDE_CONFIG_DIR:-${CLAUDE_CONFIG_DIR:-$AW_SHIM_HOME/claude-config}}"

BACKEND_BIN=""
case "$EXECUTOR_BACKEND" in
  claude)   BACKEND_BIN="$CLAUDE_BIN" ;;
  codex)    BACKEND_BIN="$CODEX_BIN" ;;
  opencode) BACKEND_BIN="$OPENCODE_BIN" ;;
  custom)   BACKEND_BIN="${AW_SHIM_CUSTOM_CMD:-}" ;;
esac

# ─── Export provider environment variables ───────────────────────────
if [ "$WIRE_PROTOCOL" = "anthropic" ]; then
  export ANTHROPIC_BASE_URL="$EFFECTIVE_BASE_URL"
  export ANTHROPIC_MODEL="$EFFECTIVE_MODEL"
  export ANTHROPIC_DEFAULT_SONNET_MODEL="$EFFECTIVE_MODEL"
  export ANTHROPIC_DEFAULT_OPUS_MODEL="$EFFECTIVE_MODEL"
  export ANTHROPIC_DEFAULT_HAIKU_MODEL="$SMALL_FAST_MODEL"
  export ANTHROPIC_SMALL_FAST_MODEL="$SMALL_FAST_MODEL"
  if [ -n "$EFFECTIVE_API_KEY" ]; then
    if [ "$AUTH_MODE" = "api_key" ]; then
      export ANTHROPIC_API_KEY="$EFFECTIVE_API_KEY"
      unset ANTHROPIC_AUTH_TOKEN
    else
      export ANTHROPIC_AUTH_TOKEN="$EFFECTIVE_API_KEY"
      unset ANTHROPIC_API_KEY
    fi
  else
    unset ANTHROPIC_API_KEY ANTHROPIC_AUTH_TOKEN
  fi
  unset CLAUDE_CODE_USE_BEDROCK CLAUDE_CODE_USE_VERTEX
else
  export OPENAI_BASE_URL="$EFFECTIVE_BASE_URL"
  export OPENAI_MODEL="$EFFECTIVE_MODEL"
  if [ -n "$EFFECTIVE_API_KEY" ]; then
    export OPENAI_API_KEY="$EFFECTIVE_API_KEY"
    if [ "$MODEL_PROVIDER" = "minimax_cn" ] || [ "$MODEL_PROVIDER" = "minimax_global" ]; then
      export MINIMAX_API_KEY="${MINIMAX_API_KEY:-$EFFECTIVE_API_KEY}"
    fi
  fi
fi

if [ "$EXECUTOR_BACKEND" = "claude" ]; then
  export CLAUDE_CONFIG_DIR="$CLAUDE_CFG_DIR"
  if [ -n "$CLAUDE_BIN" ]; then
    export CLAUDE_CODE_EXECUTABLE="$CLAUDE_BIN"
  fi
fi

DRY_RUN=0
case "${AW_SHIM_DRY_RUN:-0}" in
  1|true|TRUE|yes|YES) DRY_RUN=1 ;;
esac

if [ "$SELF_CHECK" -eq 1 ] || [ "$DRY_RUN" -eq 1 ]; then
  MODE_LABEL="dry-run"
  [ "$SELF_CHECK" -eq 1 ] && MODE_LABEL="self-check"
  KEY_CONFIGURED="false"
  [ -n "$EFFECTIVE_API_KEY" ] && KEY_CONFIGURED="true"
  MASKED_KEY="$(mask_secret "$EFFECTIVE_API_KEY")"

  cat <<EOF
{
  "ok": true,
  "mode": "$(json_escape "$MODE_LABEL")",
  "shimHome": "$(json_escape "$AW_SHIM_HOME")",
  "envFile": "$(json_escape "$ENV_FILE")",
  "envFileLoaded": $ENV_FILE_LOADED,
  "minimaxEnvFile": "$(json_escape "$MINIMAX_ENV_FILE")",
  "minimaxEnvFileLoaded": $MINIMAX_ENV_FILE_LOADED,
  "logDir": "$(json_escape "$LOG_DIR")",
  "reportedVersion": "$(json_escape "$REPORTED_VERSION")",
  "executorBackend": "$(json_escape "$EXECUTOR_BACKEND")",
  "claudeLaunchMode": "$(json_escape "$CLAUDE_LAUNCH_MODE")",
  "modelProvider": "$(json_escape "$MODEL_PROVIDER")",
  "wireProtocol": "$(json_escape "$WIRE_PROTOCOL")",
  "authMode": "$(json_escape "$AUTH_MODE")",
  "baseUrl": "$(json_escape "$EFFECTIVE_BASE_URL")",
  "model": "$(json_escape "$EFFECTIVE_MODEL")",
  "smallFastModel": "$(json_escape "$SMALL_FAST_MODEL")",
  "apiKeyConfigured": $KEY_CONFIGURED,
  "apiKeySource": "$(json_escape "$API_KEY_SOURCE")",
  "apiKeyMasked": "$(json_escape "$MASKED_KEY")",
  "nodeBin": "$(json_escape "$NODE_BIN")",
  "backendBin": "$(json_escape "$BACKEND_BIN")",
  "acpEntry": "$(json_escape "$ACP_ENTRY")",
  "claudeConfigDir": "$(json_escape "$CLAUDE_CFG_DIR")",
  "exportedEnv": {
    "ANTHROPIC_BASE_URL": "$(json_escape "${ANTHROPIC_BASE_URL:-}")",
    "ANTHROPIC_MODEL": "$(json_escape "${ANTHROPIC_MODEL:-}")",
    "ANTHROPIC_SMALL_FAST_MODEL": "$(json_escape "${ANTHROPIC_SMALL_FAST_MODEL:-}")",
    "OPENAI_BASE_URL": "$(json_escape "${OPENAI_BASE_URL:-}")",
    "OPENAI_MODEL": "$(json_escape "${OPENAI_MODEL:-}")"
  }
}
EOF
  exit 0
fi

# ─── Isolated Claude Code settings (never let ~/.claude/settings.json win) ──
# The Claude CLI merges ~/.claude/settings.json, whose `env` block may point at a
# different vendor (e.g. qwen). We hand the CLI a private, mode-0600 settings
# file (highest precedence) and delete it on exit so a stale file never leaks
# credentials.
CLAUDE_SETTINGS_TMP=""

write_claude_settings() {
  _settings_out="$1"
  _settings_entries=""
  _settings_add() {
    if [ -z "$_settings_entries" ]; then
      _settings_entries="    \"$1\": \"$2\""
    else
      _settings_entries="$_settings_entries,
    \"$1\": \"$2\""
    fi
  }

  if [ "$WIRE_PROTOCOL" = "anthropic" ]; then
    _settings_add "ANTHROPIC_BASE_URL" "$(json_escape "$EFFECTIVE_BASE_URL")"
    _settings_add "ANTHROPIC_MODEL" "$(json_escape "$EFFECTIVE_MODEL")"
    _settings_add "ANTHROPIC_DEFAULT_OPUS_MODEL" "$(json_escape "$EFFECTIVE_MODEL")"
    _settings_add "ANTHROPIC_DEFAULT_SONNET_MODEL" "$(json_escape "$EFFECTIVE_MODEL")"
    _settings_add "ANTHROPIC_DEFAULT_HAIKU_MODEL" "$(json_escape "$SMALL_FAST_MODEL")"
    _settings_add "ANTHROPIC_SMALL_FAST_MODEL" "$(json_escape "$SMALL_FAST_MODEL")"
    if [ "$AUTH_MODE" = "api_key" ]; then
      _settings_add "ANTHROPIC_API_KEY" "$(json_escape "$EFFECTIVE_API_KEY")"
      _settings_add "ANTHROPIC_AUTH_TOKEN" ""
    else
      _settings_add "ANTHROPIC_AUTH_TOKEN" "$(json_escape "$EFFECTIVE_API_KEY")"
      _settings_add "ANTHROPIC_API_KEY" ""
    fi
  else
    _settings_add "OPENAI_BASE_URL" "$(json_escape "$EFFECTIVE_BASE_URL")"
    _settings_add "OPENAI_MODEL" "$(json_escape "$EFFECTIVE_MODEL")"
  fi
  _settings_add "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC" "1"

  {
    printf '{\n'
    printf '  "model": "%s",\n' "$(json_escape "$EFFECTIVE_MODEL")"
    printf '  "env": {\n'
    printf '%s\n' "$_settings_entries"
    printf '  }\n'
    printf '}\n'
  } >"$_settings_out"
  chmod 600 "$_settings_out" 2>/dev/null || :
}

# ─── Live execution preflight checks ─────────────────────────────────
if [ -z "$EFFECTIVE_API_KEY" ] && [ -z "${AW_SHIM_PROXY_URL:-}" ]; then
  die_config "no API key configured. Set AW_API_KEY (or MINIMAX_API_KEY / ANTHROPIC_AUTH_TOKEN / OPENAI_API_KEY) in platform Environment Variables or $ENV_FILE, or run with --self-check to verify configuration." 1
fi

printf '%s launch backend=%s provider=%s protocol=%s model=%s base_url=%s key_source=%s\n' \
  "$TIMESTAMP" "$EXECUTOR_BACKEND" "$MODEL_PROVIDER" "$WIRE_PROTOCOL" "$EFFECTIVE_MODEL" "$EFFECTIVE_BASE_URL" "$API_KEY_SOURCE" \
  2>/dev/null >>"$LOG_FILE" || :

case "$EXECUTOR_BACKEND" in
  claude)
    if [ -z "$CLAUDE_BIN" ] || [ ! -x "$CLAUDE_BIN" ]; then
      die_config "claude executable not found in PATH. Install Claude Code CLI or set AW_SHIM_CLAUDE_BIN." 1
    fi
    if [ "$CLAUDE_LAUNCH_MODE" = "cli" ]; then
      _user_settings=0
      for _arg in "$@"; do
        case "$_arg" in
          --settings|--settings=*) _user_settings=1 ;;
        esac
      done
      if [ "$_user_settings" -eq 0 ]; then
        CLAUDE_SETTINGS_TMP="$(mktemp "${TMPDIR:-/tmp}/aw-shim-claude-settings.XXXXXX" 2>/dev/null || true)"
        if [ -z "$CLAUDE_SETTINGS_TMP" ]; then
          die_config "failed to create an isolated Claude settings file" 1
        fi
        chmod 600 "$CLAUDE_SETTINGS_TMP" 2>/dev/null || :
        write_claude_settings "$CLAUDE_SETTINGS_TMP"
        trap '[ -n "$CLAUDE_SETTINGS_TMP" ] && rm -f "$CLAUDE_SETTINGS_TMP"' EXIT INT TERM
        "$CLAUDE_BIN" --settings "$CLAUDE_SETTINGS_TMP" "$@"
        _claude_status=$?
        exit "$_claude_status"
      fi
      exec "$CLAUDE_BIN" "$@"
    fi
    if [ -z "$NODE_BIN" ] || [ ! -x "$NODE_BIN" ]; then
      die_config "node executable not found in PATH. Install Node.js 18+ or set AW_SHIM_NODE_BIN." 1
    fi
    if [ ! -f "$ACP_ENTRY" ]; then
      die_config "claude-code-acp entry not found at $ACP_ENTRY. Run 'cd \"$AW_SHIM_HOME\" && npm install' or set AW_SHIM_ACP_ENTRY." 1
    fi
    exec "$NODE_BIN" "$ACP_ENTRY"
    ;;
  codex)
    if [ -n "${AW_SHIM_CODEX_ACP_ENTRY:-}" ] && [ -f "$AW_SHIM_CODEX_ACP_ENTRY" ]; then
      if [ -z "$NODE_BIN" ] || [ ! -x "$NODE_BIN" ]; then
        die_config "node executable not found in PATH for AW_SHIM_CODEX_ACP_ENTRY." 1
      fi
      exec "$NODE_BIN" "$AW_SHIM_CODEX_ACP_ENTRY" "$@"
    fi
    if [ -z "$CODEX_BIN" ] || [ ! -x "$CODEX_BIN" ]; then
      die_config "codex executable not found in PATH. Install Codex CLI or set AW_SHIM_CODEX_BIN." 1
    fi
    exec "$CODEX_BIN" -m "$EFFECTIVE_MODEL" "$@"
    ;;
  opencode)
    if [ -z "$OPENCODE_BIN" ] || [ ! -x "$OPENCODE_BIN" ]; then
      die_config "opencode executable not found in PATH. Install OpenCode CLI or set AW_SHIM_OPENCODE_BIN." 1
    fi
    exec "$OPENCODE_BIN" "$@"
    ;;
  custom)
    if [ -z "${AW_SHIM_CUSTOM_CMD:-}" ]; then
      die_config "AW_EXECUTOR_BACKEND=custom requires AW_SHIM_CUSTOM_CMD to be set." 1
    fi
    exec bash -c "$AW_SHIM_CUSTOM_CMD" "$0" "$@"
    ;;
esac
