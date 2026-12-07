#!/usr/bin/env node
"use strict";

const { execFileSync, spawn, spawnSync } = require("child_process");
const crypto = require("crypto");
const path = require("path");
const fs = require("fs");
const os = require("os");
const https = require("https");
const http = require("http");

const { ensureDir, error, findOnPath, log, resolveUserPath } = require("./shared");
const {
  ensureQoderNodeVersion,
  ensureQoderReady,
  findQoderExecutable,
  isQoderFamilyProvider,
} = require("./qoder-bootstrap");
const { fetchExecutorEnvironment } = require("./executor-environment");

const VERSION = require("../package.json").version;
const AUTOWONDER_HOME = path.join(os.homedir(), ".autowonder");
const BIN_DIR = path.join(AUTOWONDER_HOME, "bin");
function daemonBinPath() {
  if (process.platform === "win32") {
    return path.join(BIN_DIR, `v${VERSION}`, "autowonder-daemon.exe");
  }
  return path.join(BIN_DIR, "autowonder-daemon");
}
const DAEMON_BIN = daemonBinPath();
const CONFIG_PATH = path.join(AUTOWONDER_HOME, "config.json");
const PID_PATH = path.join(AUTOWONDER_HOME, "daemon.pid");
const STATE_PATH = path.join(AUTOWONDER_HOME, "daemon-state.json");
const LOG_PATH = path.join(AUTOWONDER_HOME, "daemon.log");

const BINARY_BASE_URL = process.env.AUTOWONDER_BINARY_URL || "";
const SOURCE_REPO = process.env.AUTOWONDER_SOURCE_REPO || "";
const BUNDLED_BIN_DIR = path.join(__dirname, "..", "vendor");

const DEFAULT_API_ADDR = process.env.AUTOWONDER_API_ADDR || "127.0.0.1:34989";
const IS_WIN32 = process.platform === "win32";

function safeChmod(filePath, mode) {
  try { fs.chmodSync(filePath, mode); } catch {}
}

// ─── Helpers ─────────────────────────────────────────────────────────

// [autowonder-minimax patch #2] Configurable allowed provider list via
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
}

const QODER_CONTEXT_WINDOWS = new Set(["1000000", "400000", "260000"]);
const QODER_REASONING_EFFORTS = new Set(["none", "low", "medium", "high", "xhigh", "max"]);

function validateQoderOptions(flags) {
  if (flags["reasoning-effort"] && !QODER_REASONING_EFFORTS.has(flags["reasoning-effort"])) {
    error("--reasoning-effort must be one of: none, low, medium, high, xhigh, max");
    return false;
  }
  if (flags["context-window"] && !/^[1-9][0-9]*$/.test(flags["context-window"])) {
    error("--context-window must be a positive integer");
    return false;
  }
  if (flags["context-window"] && !QODER_CONTEXT_WINDOWS.has(flags["context-window"])) {
    error("--context-window must be one of: 1000000, 400000, 260000");
    return false;
  }
  return true;
}

function daemonRunning() {
  const pid = readPid();
  return Boolean(pid && processRunning(pid) && ownsDaemonProcess(pid));
}

function processRunning(pid) {
  try { process.kill(pid, 0); return true; } catch { return false; }
}

function processFingerprint(pid) {
  if (IS_WIN32) {
    const result = spawnSync("wmic", [
      "process", "where", `ProcessId=${pid}`, "get", "CreationDate,CommandLine", "/format:list",
    ], { encoding: "utf8", timeout: 3000 });
    return result.status === 0 ? (result.stdout || "").trim() : "";
  }
  const result = spawnSync("ps", ["-p", String(pid), "-o", "lstart=", "-o", "command="], {
    encoding: "utf8",
    timeout: 2000,
  });
  return result.status === 0 ? (result.stdout || "").trim() : "";
}

function legacyDaemonProcess(pid) {
  if (IS_WIN32) {
    const result = spawnSync("wmic", [
      "process", "where", `ProcessId=${pid}`, "get", "ExecutablePath", "/format:list",
    ], { encoding: "utf8", timeout: 3000 });
    if (result.status !== 0) return false;
    const output = (result.stdout || "").trim();
    const normalized = DAEMON_BIN.replace(/\//g, "\\");
    return output.includes(DAEMON_BIN) || output.includes(normalized);
  }
  const result = spawnSync("ps", ["-p", String(pid), "-o", "command="], {
    encoding: "utf8",
    timeout: 2000,
  });
  if (result.status !== 0) return false;
  const command = (result.stdout || "").trim();
  return command === DAEMON_BIN || command.startsWith(`${DAEMON_BIN} `);
}

function readDaemonState() {
  if (!fs.existsSync(STATE_PATH)) return null;
  try { return JSON.parse(fs.readFileSync(STATE_PATH, "utf8")); } catch { return null; }
}

function ownsDaemonProcess(pid) {
  const state = readDaemonState();
  if (state && state.pid === pid) {
    const fingerprint = processFingerprint(pid);
    return Boolean(fingerprint && fingerprint === state.fingerprint);
  }
  return legacyDaemonProcess(pid);
}

function clearDaemonState() {
  try { fs.unlinkSync(PID_PATH); } catch {}
  try { fs.unlinkSync(STATE_PATH); } catch {}
}

function saveDaemonState(pid, instanceId) {
  const fingerprint = processFingerprint(pid);
  if (!fingerprint) return false;
  fs.writeFileSync(PID_PATH, String(pid) + "\n");
  fs.writeFileSync(STATE_PATH, JSON.stringify({ pid, fingerprint, instanceId }) + "\n", { mode: 0o600 });
  return true;
}

async function waitForProcessExit(pid, timeoutMs = 5000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (!processRunning(pid)) return true;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  return !processRunning(pid);
}

function checkDaemonHealth(addr, instanceId) {
  return new Promise((resolve) => {
    const request = http.get(`http://${addr}/health`, { timeout: 500 }, (response) => {
      let body = "";
      response.setEncoding("utf8");
      response.on("data", (chunk) => { body += chunk; });
      response.on("end", () => {
        try {
          const health = JSON.parse(body);
          resolve(response.statusCode === 200 && health.status === "ok" && health.instanceId === instanceId);
        } catch {
          resolve(false);
        }
      });
    });
    request.on("timeout", () => request.destroy());
    request.on("error", () => resolve(false));
  });
}

async function waitForDaemonHealth(addr, pid, instanceId, timeoutMs = 5000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (!processRunning(pid)) return false;
    if (await checkDaemonHealth(addr, instanceId)) return true;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  return false;
}

function readPid() {
  if (!fs.existsSync(PID_PATH)) return null;
  const pid = parseInt(fs.readFileSync(PID_PATH, "utf8").trim(), 10);
  return pid || null;
}

function loadConfig() {
  if (!fs.existsSync(CONFIG_PATH)) return {};
  try { return JSON.parse(fs.readFileSync(CONFIG_PATH, "utf8")); } catch { return {}; }
}

function saveConfig(config) {
  ensureDir(AUTOWONDER_HOME);
  fs.writeFileSync(CONFIG_PATH, JSON.stringify(config, null, 2) + "\n", "utf8");
}

function binaryPlatformKey() {
  const platform = process.platform;
  const arch = process.arch === "arm64" ? "arm64" : "amd64";
  return `${platform}-${arch}`;
}

function binaryExists() {
  try {
    fs.accessSync(DAEMON_BIN, fs.constants.X_OK);
    return true;
  } catch { return false; }
}

function bundledBinaryPath(platform = binaryPlatformKey()) {
  const ext = IS_WIN32 ? ".exe" : "";
  return path.join(BUNDLED_BIN_DIR, `autowonder-daemon-${platform}${ext}`);
}

function installBundledBinary(source, destination) {
  const temporary = `${destination}.tmp-${process.pid}-${crypto.randomUUID()}`;
  try {
    fs.copyFileSync(source, temporary);
    safeChmod(temporary, 0o755);
    fs.renameSync(temporary, destination);
  } finally {
    try { fs.unlinkSync(temporary); } catch {}
  }
}

// ─── Binary Installation ─────────────────────────────────────────────

async function installBinary(options = {}) {
  if (binaryExists() && !options.force) {
    log("Daemon binary already installed.");
    return true;
  }

  const platform = binaryPlatformKey();
  log(`Installing autowonder-daemon for ${platform}...`);
  ensureDir(BIN_DIR);
  if (IS_WIN32) ensureDir(path.dirname(DAEMON_BIN));

  // Priority 1: bundled binary in npm package (vendor/)
  const bundledPath = bundledBinaryPath(platform);
  if (fs.existsSync(bundledPath)) {
    installBundledBinary(bundledPath, DAEMON_BIN);
    log(`Installed from bundled binary: ${DAEMON_BIN}`);
    return true;
  }

  // Priority 2: download from URL (OSS or CDN)
  if (BINARY_BASE_URL) {
    const ext = IS_WIN32 ? ".exe" : "";
    const url = `${BINARY_BASE_URL}/v${VERSION}/autowonder-daemon-${platform}${ext}`;
    const downloaded = await tryDownload(url, DAEMON_BIN);
    if (downloaded) {
      safeChmod(DAEMON_BIN, 0o755);
      log(`Downloaded daemon binary: ${DAEMON_BIN}`);
      return true;
    }
  }

  // Priority 3: build from source
  log("Pre-built binary not available. Building from source...");
  return buildFromSource();
}

function queryWindowsQoderTools() {
  const result = spawnSync(DAEMON_BIN, ["--self-check", "--qoder-windows-tools"], {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "ignore"],
    timeout: 90000,
    maxBuffer: 64 * 1024,
    windowsHide: true,
  });
  if (result.error?.code === "ETIMEDOUT") {
    error("Timed out preparing the Node.js runtime included with AutoWonder.");
    process.exit(1);
  }
  let response;
  try { response = JSON.parse(result.stdout); } catch { return undefined; }
  if (response?.qoderWindowsToolsError === "bundle_install_failed") {
    error("Could not prepare the Node.js runtime included with AutoWonder. Check the executor user's AutoWonder directory and retry.");
    process.exit(1);
  }
  if (result.status !== 0) return undefined;
  try {
    const tools = response?.qoderWindowsTools;
    if (!tools || typeof tools.version !== "string" || !/^\d+\.\d+\.\d+$/.test(tools.version)) return undefined;
    for (const [candidate, name] of [[tools.node, "node.exe"], [tools.npm, "npm-cli.js"]]) {
      if (typeof candidate !== "string" || !path.isAbsolute(candidate)
        || path.basename(candidate).toLowerCase() !== name || !fs.statSync(candidate).isFile()) return undefined;
    }
    return tools;
  } catch { return undefined; }
}

async function prepareWindowsQoderBootstrap() {
  if (!IS_WIN32) return null;
  if (!binaryExists()) {
    // Source checkouts may acquire a daemon later through the legacy flow.
    if (!fs.existsSync(bundledBinaryPath()) && !BINARY_BASE_URL) return null;
    if (!await installBinary()) process.exit(1);
  }
  return { tools: queryWindowsQoderTools() };
}

function tryDownload(url, dest) {
  return new Promise((resolve) => {
    ensureDir(path.dirname(dest));
    const client = url.startsWith("https") ? https : http;

    function doRequest(requestUrl, redirects) {
      if (redirects > 5) { resolve(false); return; }
      const parsedUrl = new URL(requestUrl);
      const options = {
        hostname: parsedUrl.hostname,
        port: parsedUrl.port || undefined,
        path: parsedUrl.pathname + parsedUrl.search,
        headers: { "User-Agent": "autowonder-npm" },
      };
      client.get(options, (res) => {
        if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
          doRequest(res.headers.location, redirects + 1);
          return;
        }
        if (res.statusCode !== 200) { res.resume(); resolve(false); return; }
        const file = fs.createWriteStream(dest);
        res.pipe(file);
        file.on("finish", () => { file.close(); resolve(true); });
        file.on("error", () => { try { fs.unlinkSync(dest); } catch {} resolve(false); });
      }).on("error", () => resolve(false));
    }
    doRequest(url, 0);
  });
}

function buildFromSource() {
  if (!SOURCE_REPO) {
    error("No pre-built binary available for this platform.");
    error("Set AUTOWONDER_SOURCE_REPO to build from source.");
    return false;
  }

  try { execFileSync(IS_WIN32 ? "where" : "which", ["go"], { stdio: "ignore" }); } catch {
    error("Go is not installed. Install Go 1.22+ or provide a pre-built binary.");
    error("  macOS: brew install go");
    error("  Linux: https://go.dev/dl/");
    return false;
  }

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "autowonder-build-"));
  try {
    log("Cloning source repository...");
    execFileSync("git", ["clone", "--depth", "1", SOURCE_REPO, tmpDir], { stdio: "inherit" });
    log("Building daemon...");
    ensureDir(BIN_DIR);
    execFileSync("go", ["build", "-o", DAEMON_BIN, "./cmd/autowonder-daemon"], { cwd: tmpDir, stdio: "inherit" });
    safeChmod(DAEMON_BIN, 0o755);
    log(`Built daemon binary: ${DAEMON_BIN}`);
    return true;
  } catch (e) {
    error(`Build failed: ${e.message}`);
    return false;
  } finally {
    try { fs.rmSync(tmpDir, { recursive: true, force: true }); } catch {}
  }
}

// ─── Commands ────────────────────────────────────────────────────────

async function cmdConnect(args) {
  const normalizedArgs = args.flatMap((arg) => {
    for (const key of ["QODER_PERSONAL_ACCESS_TOKEN", "QODERCN_PERSONAL_ACCESS_TOKEN"]) {
      const prefix = `--${key}=`;
      if (arg.startsWith(prefix)) return [`--${key}`, arg.slice(prefix.length)];
    }
    return [arg];
  });
  const flags = parseFlags(normalizedArgs, ["ws-url", "token", "executor-id", "provider", "name", "max-tasks", "model", "reasoning-effort", "context-window", "memory-mode", "settings", "workspace-root", "token-aware-enable", "QODER_PERSONAL_ACCESS_TOKEN", "QODERCN_PERSONAL_ACCESS_TOKEN"]);

  const requestedAccessTokenEnv = flags.provider === "qodercn"
    ? "QODERCN_PERSONAL_ACCESS_TOKEN"
    : "QODER_PERSONAL_ACCESS_TOKEN";
  const hasRequestedAccessToken = Object.prototype.hasOwnProperty.call(flags, requestedAccessTokenEnv);

  if (
    hasRequestedAccessToken &&
    (flags[requestedAccessTokenEnv] === "true" || !flags[requestedAccessTokenEnv].trim())
  ) {
    error(`--${requestedAccessTokenEnv} requires a non-empty value`);
    process.exit(1);
  }

  if (!flags["ws-url"] || !flags.token || !flags["executor-id"]) {
    error("Usage: autowonder connect --ws-url <url> --token <token> --executor-id <id> [--provider qoder|qodercn|claude|codex|opencode] [--workspace-root <path>]");
    process.exit(1);
  }
  const requestedProvider = flags.provider;
  if (requestedProvider) assertSupportedProvider(requestedProvider);
  if (isQoderFamilyProvider(requestedProvider) && !validateQoderOptions(flags)) process.exit(1);

  const windowsBootstrap = await prepareWindowsQoderBootstrap();
  const windowsTools = windowsBootstrap?.tools;
  const providers = detectProvider(windowsTools);
  const provider = requestedProvider || providers[0] || (windowsTools && "qoder");
  if (!provider) {
    error(`No agent CLI detected. Install one of: qodercli, qodercn, claude, codex, opencode`);
    process.exit(1);
  }
  assertSupportedProvider(provider);
  let selectedAccessTokenEnv = "";
  let hasExplicitAccessToken = false;
  let inheritedAccessToken;
  if (isQoderFamilyProvider(provider)) {
    selectedAccessTokenEnv = provider === "qodercn"
      ? "QODERCN_PERSONAL_ACCESS_TOKEN"
      : "QODER_PERSONAL_ACCESS_TOKEN";
    hasExplicitAccessToken = Object.prototype.hasOwnProperty.call(flags, selectedAccessTokenEnv);
    const inheritedAccessTokenPresent = Object.prototype.hasOwnProperty.call(process.env, selectedAccessTokenEnv);
    inheritedAccessToken = process.env[selectedAccessTokenEnv];
    if (!ensureQoderNodeVersion(provider, windowsTools)) process.exit(1);

    const fetchOptions = {
      wsUrl: flags["ws-url"],
      executorId: flags["executor-id"],
      executorToken: flags.token,
    };
    if (process.env.NODE_ENV === "test" && process.env.AUTOWONDER_TEST_EXECUTOR_ENVIRONMENT_TIMEOUT_MS) {
      fetchOptions.timeoutMs = Number.parseInt(process.env.AUTOWONDER_TEST_EXECUTOR_ENVIRONMENT_TIMEOUT_MS, 10) || 1;
    }
    const platformEnvironment = await fetchExecutorEnvironment(fetchOptions);
    const candidates = [
      hasExplicitAccessToken ? flags[selectedAccessTokenEnv] : "",
      inheritedAccessToken,
      platformEnvironment[selectedAccessTokenEnv],
    ];
    const selectedQoderToken = candidates.find((value) => typeof value === "string" && value.trim());
    const ignoredBlankInheritedToken = inheritedAccessTokenPresent && !selectedQoderToken;
    if (ignoredBlankInheritedToken) delete process.env[selectedAccessTokenEnv];
    let qoderReady = false;
    try {
      qoderReady = await ensureQoderReady(provider, {
        windowsTools,
        debug: Boolean(flags.debug),
        authenticationMode: selectedQoderToken ? "access_token" : "oauth",
        accessToken: selectedQoderToken || null,
      });
    } finally {
      if (ignoredBlankInheritedToken) process.env[selectedAccessTokenEnv] = inheritedAccessToken;
    }
    if (!qoderReady) process.exit(1);
  }

  // A version-pinned npx command must always run the binary bundled with that package.
  // Windows locks a running .exe. Its versioned path is immutable, so another
  // Executor using the same package can safely reuse it instead of replacing it.
  if (!windowsBootstrap && !await installBinary({ force: !IS_WIN32 })) process.exit(1);

  const hasProviderSettings = Boolean(flags.model || flags["reasoning-effort"]);
  if (hasProviderSettings && provider !== "codex" && !isQoderFamilyProvider(provider)) {
    error("--model and --reasoning-effort are supported only for codex, qoder and qodercn");
    process.exit(1);
  }
  if (flags["context-window"] && !isQoderFamilyProvider(provider)) {
    error("--context-window is supported only for qoder and qodercn");
    process.exit(1);
  }
  if (isQoderFamilyProvider(provider) && !validateQoderOptions(flags)) process.exit(1);
  let claudeSettingsPath = "";
  if (flags.settings) {
    if (provider !== "claude") {
      error("--settings is supported only for claude");
      process.exit(1);
    }
    claudeSettingsPath = resolveUserPath(flags.settings);
    try {
      const stat = fs.statSync(claudeSettingsPath);
      if (!stat.isFile()) throw new Error("not a regular file");
      fs.accessSync(claudeSettingsPath, fs.constants.R_OK);
    } catch {
      error(`Claude settings file does not exist or is not readable: ${claudeSettingsPath}`);
      process.exit(1);
    }
  }
  const memoryMode = flags["memory-mode"] || "platform";
  if (!["platform", "provider-local", "none"].includes(memoryMode)) {
    error("--memory-mode must be one of: platform, provider-local, none");
    process.exit(1);
  }

  const executorId = flags["executor-id"];

  const config = {
    serverUrl: flags["ws-url"],
    token: flags.token,
    executorId,
    provider,
    name: flags.name || `daemon_${provider}_${executorId}`,
    maxTasks: parseInt(flags["max-tasks"] || "10", 10),
    memoryMode,
    claudeSettingsPath,
  };
  saveConfig(config);

  log(`Connecting to ${config.serverUrl || "local mode"}...`);
  log(`Provider: ${provider}`);
  log(`Name: ${config.name}`);
  log(`Max concurrent: ${config.maxTasks}`);
  log("");

  // Start daemon in foreground (like harness connect)
  const workspaceRoot = flags["workspace-root"] && flags["workspace-root"] !== "true"
    ? path.resolve(resolveUserPath(flags["workspace-root"]))
    : path.join(os.homedir(), `autowonder_workspaces_${provider}_${executorId}`);
  const env = {
    ...process.env,
    AUTOWONDER_PROVIDER: config.provider,
    AUTOWONDER_MAX_CONCURRENT_DISPATCHES: String(config.maxTasks),
    AUTOWONDER_DAEMON_ID: config.name,
    AUTOWONDER_RUNTIME_ID: `rt_${provider}_${executorId}`,
    AUTOWONDER_WORKSPACE_ROOT: workspaceRoot,
    AUTOWONDER_LOCAL_API_ADDR: "127.0.0.1:0",
    AUTOWONDER_SERVER_WS_URL: config.serverUrl,
    AUTOWONDER_EXECUTOR_TOKEN: config.token,
    AUTOWONDER_EXECUTOR_ID: executorId,
    AUTOWONDER_MEMORY_MODE: config.memoryMode,
  };
  if (flags.model) env.AUTOWONDER_MODEL = flags.model;
  if (flags["reasoning-effort"]) env.AUTOWONDER_REASONING_EFFORT = flags["reasoning-effort"];
  if (flags["context-window"]) env.AUTOWONDER_CONTEXT_WINDOW = flags["context-window"];
  if (config.claudeSettingsPath) env.AUTOWONDER_CLAUDE_SETTINGS = config.claudeSettingsPath;
  if (flags.debug) env.AUTOWONDER_DEBUG = "1";
  if (isQoderFamilyProvider(provider) && hasExplicitAccessToken) {
    env[selectedAccessTokenEnv] = flags[selectedAccessTokenEnv];
  } else if (isQoderFamilyProvider(provider)
    && !(typeof inheritedAccessToken === "string" && inheritedAccessToken.trim())) {
    delete env[selectedAccessTokenEnv];
  }

  // The listener belongs to the shared service, never to an individual daemon.
  let stopProxyWatch = () => {};
  if (flags["token-aware-enable"]) {
    const { configuration, ensureConnectProxy, watchSharedProxy } = require("./token-proxy-manager");
    const proxy = configuration();
    proxy.debug = Boolean(flags.debug);
    proxy.helper = DAEMON_BIN;
    const requestedProxyPort = proxy.port;
    const ready = await ensureConnectProxy(proxy);
    if (proxy.port !== requestedProxyPort) {
      log(`Existing TokenProxy on ${requestedProxyPort} cannot be reused; using a separate instance on ${proxy.port}`);
    }
    env.AUTOWONDER_TOKEN_PROXY_PORT = String(proxy.port);
    env.AUTOWONDER_TOKEN_PROXY_MANAGED = "1";
    env.AUTOWONDER_TOKEN_PROXY_LEGACY_ALLOWED = "1";
    // Capability, not version: a healthy legacy/older shared listener answers
    // 405 to plain HTTP, so it must never receive HTTP_PROXY traffic.
    env.AUTOWONDER_TOKEN_PROXY_HTTP_FORWARD = ready && ready.httpForward === true ? "1" : "0";
    env.AUTOWONDER_TOKEN_PROXY_BASE_DIR = proxy.baseDir;
    env.AUTOWONDER_TOKEN_PROXY_NODE_PATH = process.execPath;
    env.AUTOWONDER_TOKEN_PROXY_SCRIPT_PATH = path.join(__dirname, "token-proxy.js");
    if (proxy.port === requestedProxyPort) {
      env.AUTOWONDER_TOKEN_PROXY_LEGACY_USAGE_LOG = path.join(proxy.baseDir, "token-usage.jsonl");
    } else {
      delete env.AUTOWONDER_TOKEN_PROXY_LEGACY_USAGE_LOG;
    }
    env.AUTOWONDER_TOKEN_PROXY_USAGE_LOG = path.join(proxy.dataDir, "token-usage.jsonl");
    env.AUTOWONDER_TOKEN_PROXY_SCOPE = proxy.scope;
    env.AUTOWONDER_TOKEN_PROXY_STATE_DIR = path.join(proxy.dataDir, "managed");
    env.AUTOWONDER_TOKEN_PROXY_CA = ready.caPath || path.join(proxy.dataDir, "managed", ready.generation, "ca.pem");
    env.NODE_EXTRA_CA_CERTS = env.AUTOWONDER_TOKEN_PROXY_CA;
    env.AUTOWONDER_TOKEN_PROXY_DIAG_LOG = path.join(proxy.dataDir, "proxy-diag.log");
    stopProxyWatch = watchSharedProxy(proxy, log);
    log(`Shared token tracking enabled (port=${proxy.port})`);
  }

  const child = spawn(DAEMON_BIN, [], { env, stdio: "inherit" });
  child.on("exit", (code) => {
    stopProxyWatch();
    process.exit(code || 0);
  });
  process.on("SIGINT", () => {
    child.kill("SIGINT");
    stopProxyWatch();
  });
  process.on("SIGTERM", () => {
    child.kill("SIGTERM");
    stopProxyWatch();
  });
}

async function cmdStart(args) {
  const flags = parseFlags(args, ["provider", "max-tasks", "addr"]);
  if (flags.provider) assertSupportedProvider(flags.provider);

  if (daemonRunning()) {
    log("Daemon is already running.");
    return true;
  }

  const windowsBootstrap = await prepareWindowsQoderBootstrap();
  const windowsTools = windowsBootstrap?.tools;
  const providers = detectProvider(windowsTools);
  const provider = flags.provider || providers[0] || (windowsTools && "qoder");
  if (!provider) {
    error(`No agent CLI detected. Install one of: qodercli, qodercn, claude, codex, opencode`);
    process.exit(1);
  }
  assertSupportedProvider(provider);
  // [autowonder-minimax patch #1] ensureQoderReady only applies to the
  // Qoder family; other supported providers skip the Qoder bootstrap.
  if (isQoderFamilyProvider(provider) && !(await ensureQoderReady(provider, { windowsTools }))) process.exit(1);

  if (!windowsBootstrap && !await installBinary()) process.exit(1);

  const addr = flags.addr || DEFAULT_API_ADDR;
  const maxTasks = flags["max-tasks"] || "10";

  log(`Starting daemon (provider=${provider}, addr=${addr})...`);

  ensureDir(AUTOWONDER_HOME);
  const logFd = fs.openSync(LOG_PATH, "a");
  const instanceId = crypto.randomUUID();
  const child = spawn(DAEMON_BIN, [], {
    detached: true,
    stdio: ["ignore", logFd, logFd],
    env: {
      ...process.env,
      AUTOWONDER_PROVIDER: provider,
      AUTOWONDER_LOCAL_API_ADDR: addr,
      AUTOWONDER_MAX_CONCURRENT_DISPATCHES: maxTasks,
      AUTOWONDER_DAEMON_INSTANCE_ID: instanceId,
      // The descriptor keeps the file open before the daemon can log anything;
      // naming the path lets the daemon reopen it and own rotation from here on.
      AUTOWONDER_DAEMON_LOG: LOG_PATH,
    },
  });
  fs.closeSync(logFd);
  fs.writeFileSync(PID_PATH, String(child.pid) + "\n");

  if (!await waitForDaemonHealth(addr, child.pid, instanceId) || !saveDaemonState(child.pid, instanceId)) {
    if (processRunning(child.pid)) {
      try { child.kill("SIGTERM"); } catch {}
      await waitForProcessExit(child.pid, 2000);
    }
    clearDaemonState();
    error(`Daemon failed to become healthy at http://${addr}/health.`);
    process.exitCode = 1;
    return false;
  }

  child.unref();

  log(`Daemon started (pid=${child.pid})`);
  log(`  API: http://${addr}`);
  log(`  Log: ${LOG_PATH}`);
  log(`  PID: ${PID_PATH}`);
  return true;
}

async function cmdStop(options = {}) {
  const pid = readPid();
  if (!pid || !processRunning(pid)) {
    if (!options.quiet) log("Daemon is not running.");
    clearDaemonState();
    return true;
  }
  if (!ownsDaemonProcess(pid)) {
    if (!options.quiet) log(`Ignoring stale daemon PID ${pid}; it belongs to another process.`);
    clearDaemonState();
    return true;
  }
  process.kill(pid, "SIGTERM");
  if (!await waitForProcessExit(pid)) {
    error(`Daemon did not stop within 5 seconds (pid=${pid}).`);
    return false;
  }
  if (!options.quiet) log(`Stopped daemon (pid=${pid})`);
  clearDaemonState();
  return true;
}

function httpGetJson(addr, urlPath, timeoutMs = 3000) {
  return new Promise((resolve) => {
    const request = http.get({ hostname: addr.split(":")[0], port: addr.split(":")[1], path: urlPath, timeout: timeoutMs }, (response) => {
      let body = "";
      response.setEncoding("utf8");
      response.on("data", (chunk) => { body += chunk; });
      response.on("end", () => {
        try { resolve({ statusCode: response.statusCode, body: JSON.parse(body) }); } catch { resolve(null); }
      });
    });
    request.on("timeout", () => request.destroy());
    request.on("error", () => resolve(null));
  });
}

function httpPostJson(addr, urlPath, body, timeoutMs = 10000) {
  return new Promise((resolve) => {
    const data = typeof body === "string" ? body : JSON.stringify(body);
    const request = http.request({
      hostname: addr.split(":")[0], port: addr.split(":")[1], path: urlPath, method: "POST", timeout: timeoutMs,
      headers: { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(data) },
    }, (response) => {
      let responseBody = "";
      response.setEncoding("utf8");
      response.on("data", (chunk) => { responseBody += chunk; });
      response.on("end", () => resolve({ statusCode: response.statusCode, body: responseBody }));
    });
    request.on("timeout", () => request.destroy());
    request.on("error", (e) => resolve({ statusCode: 0, body: e.message }));
    request.write(data);
    request.end();
  });
}

async function cmdStatus() {
  const running = daemonRunning();
  const pid = readPid();
  const config = loadConfig();

  console.log("");
  console.log(`  Status:    ${running ? "\x1b[32mrunning\x1b[0m" : "\x1b[31mstopped\x1b[0m"}`);
  if (pid && running) console.log(`  PID:       ${pid}`);
  console.log(`  Provider:  ${config.provider || "not configured"}`);
  console.log(`  Server:    ${config.serverUrl || "local only"}`);
  console.log(`  Binary:    ${binaryExists() ? DAEMON_BIN : "not installed"}`);
  console.log(`  Home:      ${AUTOWONDER_HOME}`);
  console.log("");

  if (running) {
    const health = await httpGetJson(DEFAULT_API_ADDR, "/health");
    if (health && health.statusCode === 200) {
      console.log(`  API:       http://${DEFAULT_API_ADDR} (${health.body.status})`);
    }

    const runtimes = await httpGetJson(DEFAULT_API_ADDR, "/runtimes");
    if (runtimes && runtimes.statusCode === 200) {
      for (const rt of (runtimes.body.runtimes || runtimes.body)) {
        console.log(`  Runtime:   ${rt.id} (${rt.provider}) ${rt.available ? "available" : "unavailable"}${rt.version ? " v" + rt.version : ""}`);
      }
    }
    console.log("");
  }
}

async function cmdDispatch(args) {
  if (args.length === 0) {
    error("Usage: autowonder dispatch <assignment.json | package-url>");
    process.exit(1);
  }

  if (!daemonRunning()) {
    error("Daemon is not running. Start it first: autowonder start");
    process.exit(1);
  }

  const input = args[0];
  let body;

  if (fs.existsSync(input)) {
    body = fs.readFileSync(input, "utf8");
  } else {
    error(`File not found: ${input}`);
    process.exit(1);
  }

  log(`Submitting dispatch to http://${DEFAULT_API_ADDR}...`);
  const res = await httpPostJson(DEFAULT_API_ADDR, "/dispatches/local", body);

  if (res.statusCode === 200 || res.statusCode === 202) {
    log("Dispatch submitted successfully.");
    if (res.body) console.log(res.body);
  } else {
    error(`Dispatch failed (HTTP ${res.statusCode})`);
    if (res.body) console.error(res.body);
    process.exit(1);
  }
}

async function cmdWorkitem(args) {
  const sub = args[0];
  if (sub === "upload") {
    return cmdWorkitemUpload(args.slice(1));
  }
  if (sub === "download") {
    return cmdWorkitemDownload(args.slice(1));
  }
  error(`Unknown workitem command: ${sub || "(none)"}`);
  cmdHelp();
  process.exit(1);
}

function uploadExitCode(err) {
  if (err && err.statusCode) {
    switch (err.statusCode) {
      case 401: return 3;
      case 403: return 4;
      case 404: return 5;
      case 409: return 6;
      case 413: return 7;
    }
    if (err.statusCode >= 400) return 8;
    return 9;
  }
  if (err && (err.kind === "network" || err.kind === "redirect")) return 9;
  return 2;
}

function reportUploadFailure(err, json) {
  if (json) {
    const payload = { success: false, error: err.message };
    if (err.statusCode) payload.status = err.statusCode;
    if (err.kind) payload.kind = err.kind;
    if (err.serverError) payload.server = err.serverError;
    console.log(JSON.stringify(payload));
  } else {
    error(err.message);
    if (err.serverError && (err.serverError.message || err.serverError.code)) {
      error(`server: ${err.serverError.message || "rejected"} (code ${err.serverError.code})`);
    }
  }
}

async function cmdWorkitemUpload(args) {
  const upload = require("../lib/workitem-upload");
  const json = args.includes("--json");
  try {
    const parsed = upload.parseUploadFlags(args);
    const serverUrl = upload.validateServerUrl(parsed.serverUrl);
    const workitemId = upload.validateWorkitemId(parsed.workitemId);
    const token = parsed.token || process.env.AUTOWONDER_UPLOAD_TOKEN;
    if (!token) {
      throw new upload.UploadError(
        "no upload token provided. Invoke the MCP tool autowonder.workitem_cli_upload_token to mint one, " +
        "then pass it via --token or the AUTOWONDER_UPLOAD_TOKEN environment variable.",
        { kind: "token" },
      );
    }
    const files = upload.preflightFiles(parsed.files);

    const { statusCode, body } = await upload.uploadWorkitemDocuments({
      serverUrl, workitemId, files, token,
    });

    if (statusCode === 200) {
      let parsedBody = null;
      try { parsedBody = JSON.parse(body); } catch { /* non-JSON success bodies are ignored */ }
      if (parsed.json) {
        console.log(JSON.stringify({
          success: true,
          workitemId: Number(workitemId),
          uploaded: files.map((f) => f.filename),
          response: parsedBody,
        }));
      } else {
        log(`Uploaded ${files.length} file(s) to workitem ${workitemId}: ${files.map((f) => f.filename).join(", ")}`);
      }
      return;
    }

    throw new upload.UploadError(
      `server rejected the upload (HTTP ${statusCode})`,
      { kind: "http", statusCode, serverError: upload.parseServerError(body) },
    );
  } catch (err) {
    reportUploadFailure(err, json);
    process.exit(uploadExitCode(err));
  }
}

async function cmdWorkitemDownload(args) {
  const download = require("../lib/workitem-download");
  const json = args.includes("--json");
  try {
    const parsed = download.parseDownloadFlags(args);
    const serverUrl = download.validateServerUrl(parsed.serverUrl);
    const workitemId = download.validateWorkitemId(parsed.workitemId);
    const token = parsed.token || process.env.AUTOWONDER_DOWNLOAD_TOKEN;
    if (!token) {
      throw new download.DownloadError(
        "no download token provided. Invoke the MCP tool autowonder.workitem_cli_download_token to mint one, " +
        "then pass it via --token or the AUTOWONDER_DOWNLOAD_TOKEN environment variable.",
        { kind: "token" },
      );
    }
    const outputDir = parsed.outputDir || ".";
    ensureDir(outputDir);

    const index = await download.fetchDocumentIndex({ serverUrl, workitemId, token });
    const selected = download.selectDocuments(index, parsed.files);

    const downloaded = [];
    for (const entry of selected) {
      const res = await download.downloadDocument({
        serverUrl, workitemId, artifactId: entry.id, token,
      });
      const filename = download.documentFilename(entry);
      const target = download.writeDocument({ outputDir, filename, body: res.body });
      downloaded.push({ id: entry.id, name: filename, path: target, size: res.body.length });
    }

    if (parsed.json) {
      console.log(JSON.stringify({
        success: true,
        workitemId: Number(workitemId),
        outputDir: path.resolve(outputDir),
        downloaded,
      }));
    } else {
      log(`Downloaded ${downloaded.length} file(s) from workitem ${workitemId} to ${path.resolve(outputDir)}: ${downloaded.map((d) => d.name).join(", ")}`);
    }
  } catch (err) {
    reportUploadFailure(err, json);
    process.exit(uploadExitCode(err));
  }
}

async function cmdScheduledTask(args) {
  const sub = args[0];
  if (sub === "upload") {
    return cmdScheduledTaskUpload(args.slice(1));
  }
  error(`Unknown scheduled-task command: ${sub || "(none)"}`);
  cmdHelp();
  process.exit(1);
}

async function cmdScheduledTaskUpload(args) {
  const upload = require("../lib/workitem-upload");
  const json = args.includes("--json");
  try {
    const parsed = upload.parseUploadFlags(args, {
      idFlag: "scheduled-task-id",
      idKey: "scheduledTaskId",
    });
    const serverUrl = upload.validateServerUrl(parsed.serverUrl);
    const scheduledTaskId = upload.validateScheduledTaskId(parsed.scheduledTaskId);
    const token = parsed.token || process.env.AUTOWONDER_UPLOAD_TOKEN;
    if (!token) {
      throw new upload.UploadError(
        "no upload token provided. Invoke the MCP tool autowonder.workitem_cli_upload_token to mint one, " +
        "then pass it via --token or the AUTOWONDER_UPLOAD_TOKEN environment variable.",
        { kind: "token" },
      );
    }
    const files = upload.preflightFiles(parsed.files);

    const { statusCode, body } = await upload.uploadScheduledTaskDocuments({
      serverUrl, scheduledTaskId, files, token,
    });

    if (statusCode === 200) {
      let parsedBody = null;
      try { parsedBody = JSON.parse(body); } catch { /* non-JSON success bodies are ignored */ }
      if (json) {
        console.log(JSON.stringify({
          success: true,
          scheduledTaskId: Number(scheduledTaskId),
          uploaded: files.map((f) => f.filename),
          response: parsedBody,
        }));
      } else {
        log(`Uploaded ${files.length} file(s) to scheduled task ${scheduledTaskId}: ${files.map((f) => f.filename).join(", ")}`);
      }
      return;
    }

    throw new upload.UploadError(
      `server rejected the upload (HTTP ${statusCode})`,
      { kind: "http", statusCode, serverError: upload.parseServerError(body) },
    );
  } catch (err) {
    reportUploadFailure(err, json);
    process.exit(uploadExitCode(err));
  }
}

async function cmdInstall(args) {
  const flags = parseFlags(args, ["force", "provider", "max-tasks", "addr"]);
  if (flags.provider) assertSupportedProvider(flags.provider);
  const force = flags.force === "true" || args.includes("--force");
  if (force && daemonRunning() && !await cmdStop({ quiet: true })) {
    process.exit(1);
  }
  const installed = await installBinary({ force });
  if (!installed) process.exit(1);
  if (!await cmdStart(args)) process.exit(1);
}

function cmdHelp() {
  console.log(`
  autowonder — local runtime for AI agent dispatch execution

  Usage:
    autowonder browser [start|install] [options]              Start the PRD browser MCP (Node.js 22+)
    autowonder connect --ws-url <url> --token <token> --executor-id <id>  Connect to server and run
    autowonder start [--provider <name>]                     Start daemon in background
    autowonder stop                                          Stop background daemon
    autowonder status                                        Show daemon status
    autowonder dispatch <assignment.json>                    Submit a dispatch
    autowonder install [--force]                             Install/update and start daemon
    autowonder workitem upload --server-url <url> --workitem-id <id> --file <path> [--file <path>...]
                                                             Upload local requirement/design files to a workitem
    autowonder workitem download --server-url <url> --workitem-id <id> [--file <name-or-id>...] --output-dir <dir>
                                                             Download workitem requirement/design files (no --file = all)
    autowonder scheduled-task upload --server-url <url> --scheduled-task-id <id> --file <path> [--file <path>...]
                                                             Upload local requirement/design files to a scheduled task

  Options:
    --provider <name>     Agent provider: qoder, qodercn, claude, codex, opencode (override via AW_ALLOWED_PROVIDERS; default: auto-detect; qodercn must be explicit)
    --max-tasks <n>       Max concurrent dispatches (default: 10)
    --addr <host:port>    Local API address (default: 127.0.0.1:34989)
    --ws-url <url>        Executor WebSocket endpoint
    --token <token>       Executor authentication token
    --executor-id <id>    Executor ID
    --model <model>       Default model for Codex or Qoder
    --reasoning-effort <level>  Default reasoning effort for Codex or Qoder
    --context-window <n>  Qoder context window: 1000000, 400000, or 260000
    --settings <file>     Claude settings JSON file
    --memory-mode <mode>  Memory: platform, provider-local, or none (default: platform)
    --name <name>         Runtime name (default: provider + executor ID)
    --workspace-root <path>  Workspace directory for dispatch repos
                          (default: ~/autowonder_workspaces_<provider>_<executor-id>;
                          also settable via AUTOWONDER_WORKSPACE_ROOT. On Windows use a
                          non-C drive path here when the default location is not writable)
    --debug               Stream full daemon and agent activity to console + log file
    --server-url <url>    AutoWonder server base URL (workitem/scheduled-task upload, workitem download)
    --workitem-id <id>    Target workitem ID (workitem upload/download)
    --scheduled-task-id <id>  Target scheduled task ID (scheduled-task upload)
    --file <path>         Local file to upload, repeatable (workitem/scheduled-task upload);
                          on download, a document name or artifact id to fetch, repeatable (omit for all)
    --output-dir <dir>    Directory to save downloaded files into (workitem download; default: .)
    --json                Machine-readable output (workitem/scheduled-task upload, workitem download)
    -h, --help            Show this help

  Examples:
    # Quick start — connect to server
    npx -y autowonder connect --ws-url wss://autowonder.example.com/ws/executor --token xxx --executor-id 10000 --provider qoder

    # Use a custom workspace directory (e.g. a non-C drive on Windows)
    npx -y autowonder connect --ws-url wss://autowonder.example.com/ws/executor --token xxx --executor-id 10000 --provider qoder --workspace-root D:\\autowonder

    # Local mode — start daemon, submit tasks manually
    npx -y autowonder start
    npx -y autowonder dispatch ./assignment.json

    # Upload requirement/design documents from local files
    npx -y autowonder@0.2.130 workitem upload --server-url https://private-autowonder.example.com --workitem-id 50063 --file <filepath-1> --file <filepath-2> --file <images-1> --json

    # Download workitem requirement/design documents to a local directory (omit --file for all)
    npx -y autowonder@0.2.130 workitem download --server-url https://private-autowonder.example.com --workitem-id 50063 --file <name-or-id> --output-dir <dir> --json

    # Upload requirement/design documents to a 7x24 scheduled task
    npx -y autowonder scheduled-task upload --server-url https://auto-wonder.example.com --scheduled-task-id 123 --file <filepath-1> --file <filepath-2> --json

    # Check what's happening
    npx -y autowonder status
  `);
}

// ─── Flag Parser ─────────────────────────────────────────────────────

function parseFlags(args, knownFlags) {
  const flags = {};
  for (let i = 0; i < args.length; i++) {
    const arg = args[i];
    if (arg.startsWith("--")) {
      const key = arg.slice(2);
      if (knownFlags.includes(key) && i + 1 < args.length && !args[i + 1].startsWith("--")) {
        flags[key] = args[++i];
      } else {
        flags[key] = "true";
      }
    }
  }
  return flags;
}

// ─── Windows Encoding Auto-Fix ──────────────────────────────────────

function ensureWindowsUTF8() {
  if (process.platform !== "win32") return;
  // chcp is a .com console tool and CreateProcess resolves no PATHEXT, so it is
  // addressed by full path. shell:true would join the code page into a cmd.exe
  // command line instead, which is what emits Node's DEP0190 warning.
  const chcp = path.join(process.env.SystemRoot || "C:\\Windows", "System32", "chcp.com");
  const result = spawnSync(chcp, [], { encoding: "utf8", timeout: 2000 });
  const currentCP = (result.stdout || "").match(/:\s*(\d+)/)?.[1];
  if (currentCP !== "65001") {
    spawnSync(chcp, ["65001"], { stdio: "ignore" });
  }
  process.env.PYTHONIOENCODING = process.env.PYTHONIOENCODING || "utf-8";
  process.env.PYTHONUTF8 = process.env.PYTHONUTF8 || "1";
  process.env.JAVA_TOOL_OPTIONS = process.env.JAVA_TOOL_OPTIONS || "-Dfile.encoding=UTF-8";
  if (!process.env.GIT_CONFIG_COUNT) {
    process.env.GIT_CONFIG_COUNT = "3";
    process.env.GIT_CONFIG_KEY_0 = "i18n.logOutputEncoding";
    process.env.GIT_CONFIG_VALUE_0 = "utf-8";
    process.env.GIT_CONFIG_KEY_1 = "i18n.commitEncoding";
    process.env.GIT_CONFIG_VALUE_1 = "utf-8";
    process.env.GIT_CONFIG_KEY_2 = "core.longpaths";
    process.env.GIT_CONFIG_VALUE_2 = "true";
  }
  // Persist core.longpaths in git global config so all git operations
  // (including checkpoint restore) can handle paths > MAX_PATH (260 chars).
  spawnSync("git", ["config", "--global", "core.longpaths", "true"], { stdio: "ignore", timeout: 5000 });
}

// ─── Main ────────────────────────────────────────────────────────────

async function main() {
  const args = process.argv.slice(2);
  const command = args[0] || "help";
  const commandArgs = args.slice(1);

  // Browser-only machines do not need daemon/provider setup or global Git changes.
  if (command === "browser") return require("./browser").cmdBrowser(commandArgs);
  ensureWindowsUTF8();

  switch (command) {
    case "connect":  return cmdConnect(commandArgs);
    case "start":    return cmdStart(commandArgs);
    case "stop":     return cmdStop();
    case "status":   return cmdStatus();
    case "dispatch": return cmdDispatch(commandArgs);
    case "install":  return cmdInstall(commandArgs);
    case "workitem": return cmdWorkitem(commandArgs);
    case "scheduled-task": return cmdScheduledTask(commandArgs);
    case "help":
    case "--help":
    case "-h":       return cmdHelp();
    default:
      error(`Unknown command: ${command}`);
      cmdHelp();
      process.exit(1);
  }
}

function validateProviderFlags(provider, flags) {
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
};
