#!/bin/bash

log_dir=/home/hatch/workspace/autowonder-minimax/adapter/logs
log_file=$log_dir/shim.log

mkdir -p "$log_dir" 2>/dev/null || :

timestamp=$(date '+%Y-%m-%dT%H:%M:%S%z' 2>/dev/null) || timestamp=unknown
printf -v argv_log '%q' "$0"
for arg in "$@"; do
    printf -v arg_quoted '%q' "$arg"
    argv_log+=" $arg_quoted"
done
printf -v cwd_quoted '%q' "$PWD"
printf '%s argv=%s cwd=%s\n' "$timestamp" "$argv_log" "$cwd_quoted" \
    2>/dev/null >>"$log_file" || :

for arg in "$@"; do
    case "$arg" in
        --version|-v|version)
            printf '%s\n' 'qodercli 1.1.65'
            exit 0
            ;;
        --list-models)
            printf '%s\n' 'MiniMax-M4'
            exit 0
            ;;
    esac
done

export PATH="/home/hatch/.npm-global/bin${PATH:+:$PATH}"
export CLAUDE_CODE_EXECUTABLE=/home/hatch/.npm-global/bin/claude
# Pin Claude Code's config dir to our own settings (permission allow-rules
# live there; the daemon may redirect HOME to its provider-home, so do not
# rely on ~/.claude). Auth is env-based, so relocating the config dir is safe.
export CLAUDE_CONFIG_DIR=/home/hatch/workspace/autowonder-minimax/adapter/claude-config
export ANTHROPIC_BASE_URL=http://127.0.0.1:18990
export ANTHROPIC_MODEL=MiniMax-M4
export ANTHROPIC_SMALL_FAST_MODEL=MiniMax-M4
export ANTHROPIC_AUTH_TOKEN=placeholder-via-proxy
unset ANTHROPIC_API_KEY CLAUDE_CODE_USE_BEDROCK CLAUDE_CODE_USE_VERTEX

exec node /home/hatch/workspace/autowonder-minimax/adapter/node_modules/@zed-industries/claude-code-acp/dist/index.js
