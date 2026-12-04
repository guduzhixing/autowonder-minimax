#!/usr/bin/env bash
# apply-patch.sh — replay the autowonder-minimax patch #1 onto an unpacked
# official @alicloud/autowonder package directory.
#
# What it does: allow the "claude" provider in bin/cli.js (the bundled Go
# daemon already implements it; the JS launcher hard-rejected it).
# Tested against @alicloud/autowonder 0.3.53. Every replacement is anchored
# to an exact string from that version and asserts its occurrence count, so
# if a future upstream release drifts, this script fails loudly instead of
# silently producing a half-patched file.
#
# Usage:
#   npm pack @alicloud/autowonder@0.3.53
#   tar xzf alicloud-autowonder-0.3.53.tgz
#   ./apply-patch.sh ./package
#
# Idempotent: if the patch marker is already present in bin/cli.js, the
# script exits 0 without touching the file.
set -euo pipefail

PKG_DIR="${1:?usage: apply-patch.sh <unpacked @alicloud/autowonder package dir>}"
CLI="$PKG_DIR/bin/cli.js"
[ -f "$CLI" ] || { echo "error: $CLI not found" >&2; exit 1; }

if grep -q "autowonder-minimax patch #1" "$CLI"; then
  echo "already patched: $CLI"
  exit 0
fi

python3 - "$CLI" <<'PYEOF'
import sys

path = sys.argv[1]
with open(path, "r", encoding="utf-8") as fh:
    src = fh.read()

# (old, new, expected_occurrences) — anchors verified against 0.3.53.
REPLACEMENTS = [
    # 1. Import findOnPath from ./shared (it already lives there and is used
    #    by qoder-bootstrap.js the same way) so detectProvider can probe PATH
    #    for the claude executable.
    (
        'const { ensureDir, error, log, resolveUserPath } = require("./shared");',
        'const { ensureDir, error, findOnPath, log, resolveUserPath } = require("./shared");',
        1,
    ),
    # 2. detectProvider: also detect the Claude Code CLI. qoder stays first,
    #    so the previous auto-detect default is unchanged when both exist.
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
    # 3. assertSupportedProvider: allow "claude" alongside the Qoder family.
    #    Every other provider is still rejected before anything can spawn.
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
    # 4. cmdStart guard: ensureQoderReady dereferences
    #    QODER_FAMILY_PROFILES[provider], which is undefined for claude, so an
    #    unguarded call crashes `start --provider claude`. Qoder-family
    #    behavior is byte-for-byte the old behavior (the guard was always true
    #    for them); other providers previously never reached this line.
    (
        '  if (!(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);',
        '''  // [autowonder-minimax patch #1] ensureQoderReady only applies to the
  // Qoder family; other supported providers skip the Qoder bootstrap.
  if (isQoderFamilyProvider(provider) && !(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);''',
        1,
    ),
    # 5. connect usage line.
    (
        '[--provider qoder|qodercn] [--workspace-root <path>]',
        '[--provider qoder|qodercn|claude] [--workspace-root <path>]',
        1,
    ),
    # 6. "No agent CLI detected" hint (connect + start, two occurrences).
    (
        'No agent CLI detected. Install one of: qodercli, qodercn',
        'No agent CLI detected. Install one of: qodercli, qodercn, claude',
        2,
    ),
    # 7. Help: start usage line (padding shrinks by 7 to keep the column).
    (
        '    autowonder start [--provider qoder|qodercn]              Start daemon in background',
        '    autowonder start [--provider qoder|qodercn|claude]       Start daemon in background',
        1,
    ),
    # 8. Help: --provider option description.
    (
        '--provider <name>     Agent provider: qoder, qodercn only; other providers are rejected (default: auto-detect; qodercn must be explicit)',
        '--provider <name>     Agent provider: qoder, qodercn, claude; other providers are rejected (default: auto-detect; qodercn must be explicit)',
        1,
    ),
]

for old, new, expected in REPLACEMENTS:
    count = src.count(old)
    if count != expected:
        sys.exit(
            "error: anchor found %d time(s), expected %d — upstream cli.js has "
            "drifted; re-check the patch against the new version.\nanchor: %s"
            % (count, expected, old.splitlines()[0][:80])
        )
    src = src.replace(old, new)

with open(path, "w", encoding="utf-8") as fh:
    fh.write(src)
print("patched: %s" % path)
PYEOF

if command -v node >/dev/null 2>&1; then
  node --check "$CLI"
  echo "node --check OK: $CLI"
fi
echo "done. provider 'claude' is now accepted by $CLI"
