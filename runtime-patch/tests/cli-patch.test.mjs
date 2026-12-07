import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import fs from "node:fs";
import { createRequire } from "node:module";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PATCH_DIR = path.resolve(__dirname, "..");
const REPO_ROOT = path.resolve(PATCH_DIR, "..");
const APPLY_PATCH_SH = path.join(PATCH_DIR, "apply-patch.sh");
const PATCHED_CLI_JS = path.join(PATCH_DIR, "cli.js");

function loadPatch1Baseline() {
  try {
    return execFileSync("git", ["-C", REPO_ROOT, "show", "1274992:runtime-patch/cli.js"], {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "ignore"],
    });
  } catch {
    return execFileSync("git", ["-C", REPO_ROOT, "show", "HEAD:runtime-patch/cli.js"], {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "ignore"],
    });
  }
}

function reconstructUpstream0353(patch1Source) {
  const inverseReplacements = [
    [
      'const { ensureDir, error, findOnPath, log, resolveUserPath } = require("./shared");',
      'const { ensureDir, error, log, resolveUserPath } = require("./shared");',
    ],
    [
      `function detectProvider(windowsTools) {
  const providers = [];
  if (findQoderExecutable("qoder", windowsTools)) providers.push("qoder");
  // [autowonder-minimax patch #1] Also detect the Claude Code CLI so the
  // claude provider can be auto-detected; qoder stays first, so the previous
  // default is unchanged on machines that have both.
  if (findOnPath("claude")) providers.push("claude");
  return providers;
}`,
      `function detectProvider(windowsTools) {
  const providers = [];
  if (findQoderExecutable("qoder", windowsTools)) providers.push("qoder");
  return providers;
}`,
    ],
    [
      `// The client launches the Qoder-family CLIs and — since
// [autowonder-minimax patch #1] — the Claude Code CLI: the bundled daemon
// already implements the claude provider (see the --settings handling in
// cmdConnect). Every other provider is still rejected here before any
// unsupported command can be spawned.
function assertSupportedProvider(provider) {
  if (isQoderFamilyProvider(provider) || provider === "claude") return provider;
  const shown = provider ? \`: \${provider}\` : "";
  error(\`Unsupported provider\${shown}. The AutoWonder client only launches the Qoder CLI (qodercli), Qoder CLI CN (qodercn) or Claude Code (claude) command; use --provider qoder, --provider qodercn or --provider claude\`);
  process.exit(1);
}`,
      `// The client only launches the Qoder-family CLIs, so every other provider is
// rejected here before any unsupported command can be spawned.
function assertSupportedProvider(provider) {
  if (isQoderFamilyProvider(provider)) return provider;
  const shown = provider ? \`: \${provider}\` : "";
  error(\`Unsupported provider\${shown}. The AutoWonder client only launches the Qoder CLI (qodercli) or Qoder CLI CN (qodercn) command; use --provider qoder or --provider qodercn\`);
  process.exit(1);
}`,
    ],
    [
      `  // [autowonder-minimax patch #1] ensureQoderReady only applies to the
  // Qoder family; other supported providers skip the Qoder bootstrap.
  if (isQoderFamilyProvider(provider) && !(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);`,
      `  if (!(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);`,
    ],
    [
      "[--provider qoder|qodercn|claude] [--workspace-root <path>]",
      "[--provider qoder|qodercn] [--workspace-root <path>]",
    ],
    [
      "No agent CLI detected. Install one of: qodercli, qodercn, claude",
      "No agent CLI detected. Install one of: qodercli, qodercn",
    ],
    [
      "    autowonder start [--provider qoder|qodercn|claude]       Start daemon in background",
      "    autowonder start [--provider qoder|qodercn]              Start daemon in background",
    ],
    [
      "--provider <name>     Agent provider: qoder, qodercn, claude; other providers are rejected (default: auto-detect; qodercn must be explicit)",
      "--provider <name>     Agent provider: qoder, qodercn only; other providers are rejected (default: auto-detect; qodercn must be explicit)",
    ],
  ];

  let src = patch1Source;
  for (const [patched, original] of inverseReplacements) {
    assert.ok(src.includes(patched), `Expected patch #1 snippet not found: ${patched.slice(0, 60)}`);
    src = src.replaceAll(patched, original);
  }
  assert.ok(!src.includes("autowonder-minimax patch #1"));
  return src;
}

function createTempPackageLayout(cliSource) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "aw-runtime-patch-test-"));
  const pkgDir = path.join(root, "package");
  const binDir = path.join(pkgDir, "bin");
  const vendorDir = path.join(pkgDir, "vendor");
  fs.mkdirSync(binDir, { recursive: true });
  fs.mkdirSync(vendorDir, { recursive: true });

  fs.writeFileSync(
    path.join(pkgDir, "package.json"),
    JSON.stringify({ name: "@alicloud/autowonder", version: "0.3.53" }, null, 2) + "\n",
    "utf8",
  );

  // Stub sibling runtime helper modules matching @alicloud/autowonder@0.3.53 contract.
  fs.writeFileSync(
    path.join(binDir, "shared.js"),
    `"use strict";
const fs = require("fs");
const path = require("path");
function ensureDir(dir) { fs.mkdirSync(dir, { recursive: true }); }
function log(msg) { console.log(msg); }
function error(msg) { console.error(msg); }
function resolveUserPath(p) { return path.resolve(p); }
function findOnPath(cmd) {
  const list = (process.env.MOCK_PATH_BINS || "").split(",").map((s) => s.trim()).filter(Boolean);
  return list.includes(cmd) ? "/mock/bin/" + cmd : null;
}
module.exports = { ensureDir, error, findOnPath, log, resolveUserPath };
`,
    "utf8",
  );

  fs.writeFileSync(
    path.join(binDir, "qoder-bootstrap.js"),
    `"use strict";
function isQoderFamilyProvider(p) { return p === "qoder" || p === "qodercn"; }
function findQoderExecutable(provider) {
  return process.env.MOCK_HAS_QODER === "1" ? "/mock/bin/" + provider : null;
}
function ensureQoderNodeVersion() { return true; }
async function ensureQoderReady(provider) {
  if (!isQoderFamilyProvider(provider)) {
    throw new Error("ensureQoderReady must not be called for " + provider);
  }
  return process.env.MOCK_QODER_READY !== "0";
}
module.exports = { ensureQoderNodeVersion, ensureQoderReady, findQoderExecutable, isQoderFamilyProvider };
`,
    "utf8",
  );

  fs.writeFileSync(
    path.join(binDir, "executor-environment.js"),
    `"use strict";
async function fetchExecutorEnvironment() { return {}; }
module.exports = { fetchExecutorEnvironment };
`,
    "utf8",
  );

  const arch = process.arch === "arm64" ? "arm64" : "amd64";
  const bundledDaemon = path.join(vendorDir, `autowonder-daemon-${process.platform}-${arch}`);
  fs.writeFileSync(
    bundledDaemon,
    `#!/usr/bin/env node
"use strict";
const fs = require("fs");
if (process.env.MOCK_DAEMON_ENV_OUT) {
  fs.writeFileSync(process.env.MOCK_DAEMON_ENV_OUT, JSON.stringify({
    AUTOWONDER_PROVIDER: process.env.AUTOWONDER_PROVIDER || null,
    AUTOWONDER_MODEL: process.env.AUTOWONDER_MODEL || null,
    AUTOWONDER_REASONING_EFFORT: process.env.AUTOWONDER_REASONING_EFFORT || null,
    AUTOWONDER_CONTEXT_WINDOW: process.env.AUTOWONDER_CONTEXT_WINDOW || null,
    AUTOWONDER_CLAUDE_SETTINGS: process.env.AUTOWONDER_CLAUDE_SETTINGS || null,
    AUTOWONDER_MEMORY_MODE: process.env.AUTOWONDER_MEMORY_MODE || null,
  }, null, 2));
}
process.exit(0);
`,
    { encoding: "utf8", mode: 0o755 },
  );

  fs.writeFileSync(path.join(binDir, "cli.js"), cliSource, { encoding: "utf8", mode: 0o755 });
  return { root, pkgDir, cliPath: path.join(binDir, "cli.js") };
}

test("apply-patch.sh upgrades unpatched 0.3.53 cli.js and is idempotent", (t) => {
  const patch1Src = loadPatch1Baseline();
  const upstreamSrc = reconstructUpstream0353(patch1Src);
  const expectedPatched = fs.readFileSync(PATCHED_CLI_JS, "utf8");

  const { root, pkgDir, cliPath } = createTempPackageLayout(upstreamSrc);
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));

  const firstRun = spawnSync("bash", [APPLY_PATCH_SH, pkgDir], { encoding: "utf8" });
  assert.equal(firstRun.status, 0, firstRun.stderr || firstRun.stdout);
  assert.match(firstRun.stdout, /patched \(patch #2\)/);

  const afterFirst = fs.readFileSync(cliPath, "utf8");
  assert.equal(afterFirst, expectedPatched, "patched upstream 0.3.53 must match runtime-patch/cli.js byte-for-byte");

  const secondRun = spawnSync("bash", [APPLY_PATCH_SH, pkgDir], { encoding: "utf8" });
  assert.equal(secondRun.status, 0, secondRun.stderr || secondRun.stdout);
  assert.match(secondRun.stdout, /already patched \(patch #2\)/);
  assert.equal(fs.readFileSync(cliPath, "utf8"), expectedPatched);
});

test("apply-patch.sh upgrades patch-#1 cli.js cleanly and rejects drifted files", (t) => {
  const patch1Src = loadPatch1Baseline();
  const expectedPatched = fs.readFileSync(PATCHED_CLI_JS, "utf8");

  const { root, pkgDir, cliPath } = createTempPackageLayout(patch1Src);
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));

  const upgradeRun = spawnSync("bash", [APPLY_PATCH_SH, pkgDir], { encoding: "utf8" });
  assert.equal(upgradeRun.status, 0, upgradeRun.stderr || upgradeRun.stdout);
  assert.equal(fs.readFileSync(cliPath, "utf8"), expectedPatched);

  // Drifted upstream source must fail loudly rather than producing a half-patched file.
  const driftedLayout = createTempPackageLayout("function detectProvider() { return []; }\n");
  t.after(() => fs.rmSync(driftedLayout.root, { recursive: true, force: true }));
  const driftedRun = spawnSync("bash", [APPLY_PATCH_SH, driftedLayout.pkgDir], { encoding: "utf8" });
  assert.notEqual(driftedRun.status, 0);
  assert.match(driftedRun.stderr + driftedRun.stdout, /drifted/i);
});

test("AW_ALLOWED_PROVIDERS parsing, provider validation, and auto-detection priority", (t) => {
  const expectedPatched = fs.readFileSync(PATCHED_CLI_JS, "utf8");
  const { root, cliPath } = createTempPackageLayout(expectedPatched);
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));

  const req = createRequire(import.meta.url);
  const cli = req(cliPath);

  assert.deepEqual(cli.DEFAULT_ALLOWED_PROVIDERS, ["qoder", "qodercn", "claude", "codex", "opencode"]);

  // Default allowed providers
  const prevAllowed = process.env.AW_ALLOWED_PROVIDERS;
  const prevQoder = process.env.MOCK_HAS_QODER;
  const prevPathBins = process.env.MOCK_PATH_BINS;
  t.after(() => {
    if (prevAllowed === undefined) delete process.env.AW_ALLOWED_PROVIDERS;
    else process.env.AW_ALLOWED_PROVIDERS = prevAllowed;
    if (prevQoder === undefined) delete process.env.MOCK_HAS_QODER;
    else process.env.MOCK_HAS_QODER = prevQoder;
    if (prevPathBins === undefined) delete process.env.MOCK_PATH_BINS;
    else process.env.MOCK_PATH_BINS = prevPathBins;
  });

  delete process.env.AW_ALLOWED_PROVIDERS;
  for (const p of ["qoder", "qodercn", "claude", "codex", "opencode"]) {
    assert.equal(cli.isSupportedProvider(p), true, `${p} should be supported by default`);
    assert.equal(cli.assertSupportedProvider(p), p);
  }
  assert.equal(cli.isSupportedProvider("cursor"), false);
  assert.equal(cli.isSupportedProvider("gemini"), false);
  assert.equal(cli.isSupportedProvider(""), false);

  // Auto-detect order: qoder stays first when installed; qodercn is never auto-detected.
  process.env.MOCK_HAS_QODER = "1";
  process.env.MOCK_PATH_BINS = "opencode,codex,claude,qodercn";
  assert.deepEqual(cli.detectProvider(), ["qoder", "claude", "codex", "opencode"]);

  process.env.MOCK_HAS_QODER = "0";
  assert.deepEqual(cli.detectProvider(), ["claude", "codex", "opencode"]);

  // Custom AW_ALLOWED_PROVIDERS restricts and extends allowed non-Qoder providers.
  process.env.AW_ALLOWED_PROVIDERS = " codex , gemini ";
  assert.equal(cli.isSupportedProvider("qoder"), true, "Qoder family stays supported");
  assert.equal(cli.isSupportedProvider("qodercn"), true, "Qoder CN stays supported");
  assert.equal(cli.isSupportedProvider("codex"), true);
  assert.equal(cli.isSupportedProvider("gemini"), true);
  assert.equal(cli.isSupportedProvider("claude"), false, "claude excluded when omitted from AW_ALLOWED_PROVIDERS");
  assert.equal(cli.isSupportedProvider("opencode"), false);

  process.env.MOCK_PATH_BINS = "claude,codex,opencode,gemini";
  assert.deepEqual(cli.detectProvider(), ["codex", "gemini"]);
});

test("cmdConnect handles provider flags across codex, opencode, claude, and qoder", (t) => {
  const expectedPatched = fs.readFileSync(PATCHED_CLI_JS, "utf8");
  const { root, cliPath } = createTempPackageLayout(expectedPatched);
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));

  const fakeHome = path.join(root, "home");
  fs.mkdirSync(fakeHome, { recursive: true });
  const envOut = path.join(root, "daemon-env.json");
  const settingsFile = path.join(root, "claude-settings.json");
  fs.writeFileSync(settingsFile, JSON.stringify({ env: { ANTHROPIC_MODEL: "MiniMax-M2.7" } }), "utf8");

  const runConnect = (extraArgs, extraEnv = {}) => {
    try { fs.unlinkSync(envOut); } catch {}
    const res = spawnSync(
      process.execPath,
      [
        cliPath,
        "connect",
        "--ws-url",
        "ws://127.0.0.1:18081/ws/executor",
        "--token",
        "tok-test",
        "--executor-id",
        "1001",
        ...extraArgs,
      ],
      {
        encoding: "utf8",
        env: {
          ...process.env,
          HOME: fakeHome,
          USERPROFILE: fakeHome,
          MOCK_DAEMON_ENV_OUT: envOut,
          MOCK_HAS_QODER: "1",
          MOCK_PATH_BINS: "claude,codex,opencode",
          ...extraEnv,
        },
      },
    );
    const captured = fs.existsSync(envOut) ? JSON.parse(fs.readFileSync(envOut, "utf8")) : null;
    return { ...res, captured };
  };

  // 1. codex with --model and --reasoning-effort
  const codexRes = runConnect(["--provider", "codex", "--model", "MiniMax-M2.7", "--reasoning-effort", "high"]);
  assert.equal(codexRes.status, 0, codexRes.stderr);
  assert.equal(codexRes.captured.AUTOWONDER_PROVIDER, "codex");
  assert.equal(codexRes.captured.AUTOWONDER_MODEL, "MiniMax-M2.7");
  assert.equal(codexRes.captured.AUTOWONDER_REASONING_EFFORT, "high");

  // 2. opencode without flags
  const opencodeRes = runConnect(["--provider", "opencode", "--memory-mode", "none"]);
  assert.equal(opencodeRes.status, 0, opencodeRes.stderr);
  assert.equal(opencodeRes.captured.AUTOWONDER_PROVIDER, "opencode");
  assert.equal(opencodeRes.captured.AUTOWONDER_MEMORY_MODE, "none");

  // 3. claude with --settings
  const claudeRes = runConnect(["--provider", "claude", "--settings", settingsFile]);
  assert.equal(claudeRes.status, 0, claudeRes.stderr);
  assert.equal(claudeRes.captured.AUTOWONDER_PROVIDER, "claude");
  assert.equal(claudeRes.captured.AUTOWONDER_CLAUDE_SETTINGS, settingsFile);

  // 4. qoder with --model, --reasoning-effort, --context-window
  const qoderRes = runConnect([
    "--provider",
    "qoder",
    "--model",
    "qmodel_latest",
    "--reasoning-effort",
    "medium",
    "--context-window",
    "260000",
  ]);
  assert.equal(qoderRes.status, 0, qoderRes.stderr);
  assert.equal(qoderRes.captured.AUTOWONDER_PROVIDER, "qoder");
  assert.equal(qoderRes.captured.AUTOWONDER_MODEL, "qmodel_latest");
  assert.equal(qoderRes.captured.AUTOWONDER_REASONING_EFFORT, "medium");
  assert.equal(qoderRes.captured.AUTOWONDER_CONTEXT_WINDOW, "260000");

  // 5. Rejected flag/provider combinations
  const badProvider = runConnect(["--provider", "cursor"]);
  assert.notEqual(badProvider.status, 0);
  assert.match(badProvider.stderr, /Unsupported provider: cursor/);

  const blockedByEnv = runConnect(["--provider", "codex"], { AW_ALLOWED_PROVIDERS: "qoder,claude" });
  assert.notEqual(blockedByEnv.status, 0);
  assert.match(blockedByEnv.stderr, /Unsupported provider: codex/);

  const badClaudeModel = runConnect(["--provider", "claude", "--model", "MiniMax-M2.7"]);
  assert.notEqual(badClaudeModel.status, 0);
  assert.match(badClaudeModel.stderr, /--model and --reasoning-effort are supported only for codex, qoder and qodercn/);

  const badCodexWindow = runConnect(["--provider", "codex", "--context-window", "1000000"]);
  assert.notEqual(badCodexWindow.status, 0);
  assert.match(badCodexWindow.stderr, /--context-window is supported only for qoder and qodercn/);

  const badCodexSettings = runConnect(["--provider", "codex", "--settings", settingsFile]);
  assert.notEqual(badCodexSettings.status, 0);
  assert.match(badCodexSettings.stderr, /--settings is supported only for claude/);
});
