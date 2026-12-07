#!/usr/bin/env bash
# apply-patch.sh — replay the autowonder-minimax patch (#1 + #2) onto an
# unpacked official @alicloud/autowonder package directory.
#
# What it does:
#   - Patch #1: import findOnPath and guard ensureQoderReady in cmdStart for
#     non-Qoder providers.
#   - Patch #2: support configurable allowed providers via AW_ALLOWED_PROVIDERS
#     (default: qoder,qodercn,claude,codex,opencode), auto-detect allowed CLIs
#     in priority order (qoder first; qodercn remains explicit-only), preserve
#     provider-specific flag guards (--model/--reasoning-effort for codex &
#     Qoder, --context-window for Qoder, --settings for claude), and guard
#     main() with require.main === module for automated testing.
#
# Tested against @alicloud/autowonder 0.3.53 (both unpatched upstream bin/cli.js
# and patch-#1-applied bin/cli.js). Every replacement is anchored to an exact
# string and asserts its occurrence count, failing loudly if upstream drifts.
#
# Usage:
#   npm pack @alicloud/autowonder@0.3.53
#   tar xzf alicloud-autowonder-0.3.53.tgz
#   ./runtime-patch/apply-patch.sh ./package
#
# Idempotent: if the patch #2 marker is already present in bin/cli.js, the
# script exits 0 without touching the file.
set -euo pipefail

PKG_DIR="${1:?usage: apply-patch.sh <unpacked @alicloud/autowonder package dir>}"
CLI="$PKG_DIR/bin/cli.js"
if [ ! -f "$CLI" ] && [ -f "$PKG_DIR/cli.js" ]; then
  CLI="$PKG_DIR/cli.js"
fi
[ -f "$CLI" ] || { echo "error: $CLI not found" >&2; exit 1; }

if grep -q "autowonder-minimax patch #2" "$CLI"; then
  echo "already patched (patch #2): $CLI"
  exit 0
fi

python3 - "$CLI" <<'PYEOF'
import sys

path = sys.argv[1]
with open(path, "r", encoding="utf-8") as fh:
    src = fh.read()

PATCH_1_REPLACEMENTS = [
    (
        'const { ensureDir, error, log, resolveUserPath } = require("./shared");',
        'const { ensureDir, error, findOnPath, log, resolveUserPath } = require("./shared");',
        1,
    ),
    (
        '''function detectProvider(windowsTools) {
  const providers = [];
  if (findQoderExecutable("qoder", windowsTools)) providers.push("qoder");
  return providers;
}''',
        '''function detectProvider(windowsTools) {
  const providers = [];
  if (findQoderExecutable("qoder", windowsTools)) providers.push("qoder");
  // [autowonder-minimax patch #1] Also detect the Claude Code CLI so the
  // claude provider can be auto-detected; qoder stays first, so the previous
  // default is unchanged on machines that have both.
  if (findOnPath("claude")) providers.push("claude");
  return providers;
}''',
        1,
    ),
    (
        '''// The client only launches the Qoder-family CLIs, so every other provider is
// rejected here before any unsupported command can be spawned.
function assertSupportedProvider(provider) {
  if (isQoderFamilyProvider(provider)) return provider;
  const shown = provider ? `: ${provider}` : "";
  error(`Unsupported provider${shown}. The AutoWonder client only launches the Qoder CLI (qodercli) or Qoder CLI CN (qodercn) command; use --provider qoder or --provider qodercn`);
  process.exit(1);
}''',
        '''// The client launches the Qoder-family CLIs and — since
// [autowonder-minimax patch #1] — the Claude Code CLI: the bundled daemon
// already implements the claude provider (see the --settings handling in
// cmdConnect). Every other provider is still rejected here before any
// unsupported command can be spawned.
function assertSupportedProvider(provider) {
  if (isQoderFamilyProvider(provider) || provider === "claude") return provider;
  const shown = provider ? `: ${provider}` : "";
  error(`Unsupported provider${shown}. The AutoWonder client only launches the Qoder CLI (qodercli), Qoder CLI CN (qodercn) or Claude Code (claude) command; use --provider qoder, --provider qodercn or --provider claude`);
  process.exit(1);
}''',
        1,
    ),
    (
        '  if (!(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);',
        '''  // [autowonder-minimax patch #1] ensureQoderReady only applies to the
  // Qoder family; other supported providers skip the Qoder bootstrap.
  if (isQoderFamilyProvider(provider) && !(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);''',
        1,
    ),
    (
        '[--provider qoder|qodercn] [--workspace-root <path>]',
        '[--provider qoder|qodercn|claude] [--workspace-root <path>]',
        1,
    ),
    (
        'No agent CLI detected. Install one of: qodercli, qodercn',
        'No agent CLI detected. Install one of: qodercli, qodercn, claude',
        2,
    ),
    (
        '    autowonder start [--provider qoder|qodercn]              Start daemon in background',
        '    autowonder start [--provider qoder|qodercn|claude]       Start daemon in background',
        1,
    ),
    (
        '--provider <name>     Agent provider: qoder, qodercn only; other providers are rejected (default: auto-detect; qodercn must be explicit)',
        '--provider <name>     Agent provider: qoder, qodercn, claude; other providers are rejected (default: auto-detect; qodercn must be explicit)',
        1,
    ),
]

PATCH_2_REPLACEMENTS = [
    (
        '''function detectProvider(windowsTools) {
  const providers = [];
  if (findQoderExecutable("qoder", windowsTools)) providers.push("qoder");
  // [autowonder-minimax patch #1] Also detect the Claude Code CLI so the
  // claude provider can be auto-detected; qoder stays first, so the previous
  // default is unchanged on machines that have both.
  if (findOnPath("claude")) providers.push("claude");
  return providers;
}

// The client launches the Qoder-family CLIs and — since
// [autowonder-minimax patch #1] — the Claude Code CLI: the bundled daemon
// already implements the claude provider (see the --settings handling in
// cmdConnect). Every other provider is still rejected here before any
// unsupported command can be spawned.
function assertSupportedProvider(provider) {
  if (isQoderFamilyProvider(provider) || provider === "claude") return provider;
  const shown = provider ? `: ${provider}` : "";
  error(`Unsupported provider${shown}. The AutoWonder client only launches the Qoder CLI (qodercli), Qoder CLI CN (qodercn) or Claude Code (claude) command; use --provider qoder, --provider qodercn or --provider claude`);
  process.exit(1);
}''',
        '''// [autowonder-minimax patch #2] Configurable allowed provider list via
// AW_ALLOWED_PROVIDERS (comma-separated, default: qoder,qodercn,claude,codex,opencode).
const DEFAULT_ALLOWED_PROVIDERS = Object.freeze([
  "qoder",
  "qodercn",
  "claude",
  "codex",
  "opencode",
]);
const AUTO_DETECT_CANDIDATES = Object.freeze(["claude", "codex", "opencode"]);

function parseAllowedProviders(raw = process.env.AW_ALLOWED_PROVIDERS) {
  const tokens = typeof raw === "string" && raw.trim()
    ? raw.split(",")
    : DEFAULT_ALLOWED_PROVIDERS;
  const allowed = new Set();
  for (const token of tokens) {
    const normalized = String(token).trim().toLowerCase();
    if (normalized) allowed.add(normalized);
  }
  return allowed;
}

function formatAllowedProviders(allowed = parseAllowedProviders()) {
  const ordered = ["qoder", "qodercn"];
  for (const candidate of allowed) {
    if (!ordered.includes(candidate)) ordered.push(candidate);
  }
  return ordered;
}

function isSupportedProvider(provider, allowed = parseAllowedProviders()) {
  if (typeof provider !== "string") return false;
  const normalized = provider.trim();
  if (!normalized) return false;
  return isQoderFamilyProvider(normalized) || allowed.has(normalized);
}

function detectProvider(windowsTools) {
  const allowed = parseAllowedProviders();
  const providers = [];
  if (findQoderExecutable("qoder", windowsTools)) providers.push("qoder");
  // [autowonder-minimax patch #1/#2] Probe allowed non-Qoder CLIs in priority
  // order while keeping qoder first (qodercn remains explicit-only).
  const candidates = [...AUTO_DETECT_CANDIDATES];
  for (const extra of allowed) {
    if (extra !== "qoder" && extra !== "qodercn" && !candidates.includes(extra)) {
      candidates.push(extra);
    }
  }
  for (const candidate of candidates) {
    if (allowed.has(candidate) && findOnPath(candidate)) {
      providers.push(candidate);
    }
  }
  return providers;
}

function assertSupportedProvider(provider) {
  const allowed = parseAllowedProviders();
  if (isSupportedProvider(provider, allowed)) return provider.trim();
  const shown = provider ? `: ${provider}` : "";
  const supported = formatAllowedProviders(allowed);
  const flagsHint = supported.map((p) => `--provider ${p}`).join(", ");
  error(
    `Unsupported provider${shown}. Allowed providers: ${supported.join(", ")} ` +
    `(configurable via AW_ALLOWED_PROVIDERS; use ${flagsHint})`
  );
  process.exit(1);
}''',
        1,
    ),
    (
        '[--provider qoder|qodercn|claude] [--workspace-root <path>]',
        '[--provider qoder|qodercn|claude|codex|opencode] [--workspace-root <path>]',
        1,
    ),
    (
        'No agent CLI detected. Install one of: qodercli, qodercn, claude',
        'No agent CLI detected. Install one of: qodercli, qodercn, claude, codex, opencode',
        2,
    ),
    (
        '    autowonder start [--provider qoder|qodercn|claude]       Start daemon in background',
        '    autowonder start [--provider <name>]                     Start daemon in background',
        1,
    ),
    (
        '--provider <name>     Agent provider: qoder, qodercn, claude; other providers are rejected (default: auto-detect; qodercn must be explicit)',
        '--provider <name>     Agent provider: qoder, qodercn, claude, codex, opencode (override via AW_ALLOWED_PROVIDERS; default: auto-detect; qodercn must be explicit)',
        1,
    ),
    (
        '''main().catch((e) => {
  error(e.message || String(e));
  process.exit(1);
});''',
        '''function validateProviderFlags(provider, flags) {
  const hasProviderSettings = Boolean(flags.model || flags["reasoning-effort"]);
  if (hasProviderSettings && provider !== "codex" && !isQoderFamilyProvider(provider)) {
    return {
      ok: false,
      reason: "--model and --reasoning-effort are supported only for codex, qoder and qodercn",
    };
  }
  if (flags["context-window"] && !isQoderFamilyProvider(provider)) {
    return {
      ok: false,
      reason: "--context-window is supported only for qoder and qodercn",
    };
  }
  if (isQoderFamilyProvider(provider) && !validateQoderOptions(flags)) {
    return {
      ok: false,
      reason: "invalid Qoder options",
    };
  }
  if (flags.settings && provider !== "claude") {
    return {
      ok: false,
      reason: "--settings is supported only for claude",
    };
  }
  return { ok: true, reason: null };
}

if (require.main === module) {
  main().catch((e) => {
    error(e.message || String(e));
    process.exit(1);
  });
}

module.exports = {
  DEFAULT_ALLOWED_PROVIDERS,
  AUTO_DETECT_CANDIDATES,
  parseAllowedProviders,
  formatAllowedProviders,
  isSupportedProvider,
  assertSupportedProvider,
  detectProvider,
  validateQoderOptions,
  validateProviderFlags,
  parseFlags,
};''',
        1,
    ),
]


def apply_stage(text, stage_name, replacements):
    for old, new, expected in replacements:
        count = text.count(old)
        if count != expected:
            sys.exit(
                "error (%s): anchor found %d time(s), expected %d — upstream cli.js has "
                "drifted; re-check the patch against the new version.\nanchor: %s"
                % (stage_name, count, expected, old.splitlines()[0][:80])
            )
        text = text.replace(old, new)
    return text


if "autowonder-minimax patch #1" not in src:
    src = apply_stage(src, "patch #1", PATCH_1_REPLACEMENTS)

src = apply_stage(src, "patch #2", PATCH_2_REPLACEMENTS)

with open(path, "w", encoding="utf-8") as fh:
    fh.write(src)
print("patched (patch #2): %s" % path)
PYEOF

if command -v node >/dev/null 2>&1; then
  node --check "$CLI"
  echo "node --check OK: $CLI"
fi
echo "done. providers configured via AW_ALLOWED_PROVIDERS (default: qoder,qodercn,claude,codex,opencode) are now accepted by $CLI"
