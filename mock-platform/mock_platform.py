#!/usr/bin/env python3
"""Minimal AutoWonder platform mock for issue #5 E2E verification.

Single-port (default 18081) asyncio server combining:
  - WebSocket endpoint /ws/executor (hand-rolled RFC6455) for the Runtime daemon
  - HTTP: task package download, daemon callback paths (/api/daemon/...),
    and a minimal MCP JSON-RPC endpoint (/api/mcp)

On the first daemon heartbeat (or 4s after connect) it sends one TASK_DISPATCH
whose package instructs the agent to create a proof file. All frames and HTTP
requests are logged under logs/.
"""
import asyncio
import base64
import hashlib
import io
import json
import os
import struct
import sys
import time
import zipfile
from datetime import datetime, timezone
from urllib.parse import parse_qs, urlparse

BASE = os.path.dirname(os.path.abspath(__file__))
LOGDIR = os.path.join(BASE, "logs")
RECVDIR = os.path.join(BASE, "received")
os.makedirs(LOGDIR, exist_ok=True)
os.makedirs(RECVDIR, exist_ok=True)

PORT = int(os.environ.get("MOCK_PORT", "18081"))
HOSTPORT = f"127.0.0.1:{PORT}"

DISPATCH_ID = 9001
EXECUTOR_ID = 1001
TENANT_ID = 1
WORKITEM_ID = 5001
AGENT_ID = 7001
AGENT_VERSION_ID = 7002
IDEMPOTENCY_KEY = "mock-e2e-9001"

WS_LOG = open(os.path.join(LOGDIR, "mock-ws.log"), "a", buffering=1)
HTTP_LOG = open(os.path.join(LOGDIR, "mock-http.log"), "a", buffering=1)


def ts():
    return datetime.now(timezone.utc).isoformat()


def wslog(msg):
    WS_LOG.write(f"{ts()} {msg}\n")


def httplog(msg):
    HTTP_LOG.write(f"{ts()} {msg}\n")


# --------------------------------------------------------------------------
# Task package construction (mirrors TaskPackager.assembleZip)
# --------------------------------------------------------------------------

def sha256_prefixed(data: bytes) -> str:
    return "sha256:" + hashlib.sha256(data).hexdigest()


def capability_tree_digest(file_digests: dict) -> str:
    h = hashlib.sha256()
    for name in sorted(file_digests):
        if name != "skills.json" and name != "hooks.json" and not name.startswith("capabilities/"):
            continue
        h.update(name.encode())
        h.update(b"\x00")
        h.update(file_digests[name].encode())
        h.update(b"\n")
    return "sha256:" + h.hexdigest()


def build_package() -> bytes:
    workitem = (
        "# Mock platform E2E proof task\n\n"
        "You are executing a verification task dispatched through the AutoWonder "
        "runtime pipeline. Do exactly the following, nothing more:\n\n"
        "1. Create the file `artifacts/output/deliverables/proof.txt` (relative to the "
        "task workspace root) whose entire content is the single line "
        "`MOCK_PLATFORM_E2E_OK` followed by a newline.\n"
        "2. Create the file `artifacts/output/deliverables/conclusion.md` containing one "
        "short paragraph stating that the proof file was created successfully.\n"
        "3. Read both files back to verify they exist, then finish.\n"
    )
    files = {}
    files["workitem.md"] = workitem.encode()
    files["identity.json"] = json.dumps({
        "name": "Mock Engineer",
        "roleCode": "ENGINEER",
        "businessBackground": "Automated end-to-end verification of the AutoWonder dispatch pipeline.",
        "responsibilities": "Follow the workitem instructions exactly and produce the requested deliverables.",
    }).encode()
    files["repos.json"] = json.dumps({"repos": []}).encode()
    files["policy.json"] = json.dumps({
        "allowCommit": False, "allowPush": False, "allowNetwork": False,
    }).encode()
    files["skills.json"] = json.dumps({
        "schemaVersion": "autowonder.capabilities.v1",
        "skills": [],
        "mcpServers": [{
            "name": "autowonder",
            "transport": "http",
            "url": f"http://{HOSTPORT}/api/mcp",
            "authType": "autowonder-dispatch",
            "required": True,
        }],
        "plugins": [],
    }).encode()
    files["sdlc.json"] = json.dumps({
        "workflow": "interaction-only",
        "currentStepId": "interaction",
        "steps": [{
            "id": "interaction", "kind": "interaction", "required": True,
            "checklist": [], "gatePolicy": {},
        }],
        "outputContract": {},
    }).encode()

    digests = {name: sha256_prefixed(data) for name, data in files.items()}
    manifest = {
        "schemaVersion": "autoWonder.taskPackage.v1",
        "packageId": f"pkg_{DISPATCH_ID}",
        "capabilityTreeDigest": capability_tree_digest(digests),
        "tenantId": str(TENANT_ID),
        "workitemId": str(WORKITEM_ID),
        "workType": "",
        "taskPatternKey": "",
        "sessionRole": "",
        "trialId": "",
        "trialArm": "",
        "dispatchId": str(DISPATCH_ID),
        "sourceDispatchId": "",
        "attempt": 1,
        "idempotencyKey": IDEMPOTENCY_KEY,
        "sdlcId": "",
        "sdlcStepId": "",
        "agentId": str(AGENT_ID),
        "agentVersionId": str(AGENT_VERSION_ID),
        "executorId": str(EXECUTOR_ID),
        "roleCode": "ENGINEER",
        "roleName": "Mock Engineer",
        "createdAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "fileDigests": digests,
        "teammates": [],
        "requirementDocuments": [],
    }
    files["manifest.json"] = json.dumps(manifest).encode()

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in files.items():
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.external_attr = 0o644 << 16
            z.writestr(info, data)
    return buf.getvalue()


PACKAGE = build_package()
PKG_MD5 = hashlib.md5(PACKAGE).hexdigest()
PKG_SHA256 = hashlib.sha256(PACKAGE).hexdigest()
PKG_SIZE = len(PACKAGE)


def dispatch_frame() -> str:
    frame = {
        "type": "TASK_DISPATCH",
        "dispatchId": DISPATCH_ID,
        "executorId": EXECUTOR_ID,
        "tenantId": TENANT_ID,
        "workitemId": WORKITEM_ID,
        "idempotencyKey": IDEMPOTENCY_KEY,
        "agentId": AGENT_ID,
        "agentVersionId": AGENT_VERSION_ID,
        "attempt": 1,
        "downloadUrl": f"http://{HOSTPORT}/pkg/{DISPATCH_ID}.zip",
        "md5": PKG_MD5,
        "size": PKG_SIZE,
        "packageId": f"pkg_{DISPATCH_ID}",
        "checksum": "sha256:" + PKG_SHA256,
        "checksumAlgorithm": "sha256",
        "checksumScope": "zip_archive",
        "allowCommit": False,
        "allowPush": False,
        "allowNetwork": False,
        "packageRefreshPath": f"/api/daemon/dispatches/{DISPATCH_ID}/package-url",
        "artifactUploadPath": f"/api/daemon/dispatches/{DISPATCH_ID}/artifacts",
        "usageReportPath": f"/api/daemon/dispatches/{DISPATCH_ID}/usage",
        "checkpointUploadPath": f"/api/daemon/dispatches/{DISPATCH_ID}/checkpoint",
        "checkpointRefreshPath": f"/api/daemon/dispatches/{DISPATCH_ID}/checkpoint-url",
        "memorySnapshotPath": f"/api/daemon/dispatches/{DISPATCH_ID}/memory/snapshot",
        "memoryChangesPath": f"/api/daemon/dispatches/{DISPATCH_ID}/memory/changes",
        "memoryMutationPath": f"/api/daemon/dispatches/{DISPATCH_ID}/memory/mutations",
        "memoryRecallPath": f"/api/daemon/dispatches/{DISPATCH_ID}/memory/recalls",
        "memoryStartingRevisions": {},
        "dispatchMcpToken": "mock-dispatch-token",
        "environmentVariables": {},
    }
    return json.dumps(frame)


# --------------------------------------------------------------------------
# HTTP handling
# --------------------------------------------------------------------------

def parse_multipart(body: bytes, content_type: str):
    """Return (fields: dict[str,str], files: list[(fieldname, filename, bytes)])."""
    fields, files = {}, []
    if "boundary=" not in content_type:
        return fields, files
    boundary = content_type.split("boundary=", 1)[1].strip().strip('"').encode()
    parts = body.split(b"--" + boundary)
    for part in parts:
        if b"\r\n\r\n" not in part:
            continue
        head, data = part.split(b"\r\n\r\n", 1)
        if data.endswith(b"\r\n"):
            data = data[:-2]
        if data.endswith(b"--"):
            data = data[:-2]
        headers = {}
        for line in head.decode("utf-8", "replace").split("\r\n"):
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()
        disp = headers.get("content-disposition", "")
        name = ""
        filename = None
        for token in disp.split(";"):
            token = token.strip()
            if token.startswith("name="):
                name = token[5:].strip('"')
            elif token.startswith("filename="):
                filename = token[9:].strip('"')
        if filename is not None:
            files.append((name, filename, data))
        elif name:
            fields[name] = data.decode("utf-8", "replace")
    return fields, files


def mcp_response(payload: bytes):
    """Minimal streamable-HTTP MCP endpoint. Returns (status, headers, body)."""
    try:
        req = json.loads(payload or b"{}")
    except Exception:
        return 400, {}, b'{"error":"bad json"}'
    if isinstance(req, list):
        req = req[0] if req else {}
    method = req.get("method", "")
    rid = req.get("id")
    httplog(f"MCP method={method} id={rid}")
    if rid is None:  # notification
        return 202, {}, b""
    if method == "initialize":
        result = {
            "protocolVersion": "2025-03-26",
            "capabilities": {"tools": {}},
            "serverInfo": {"name": "autowonder-mock", "version": "0.1"},
        }
    elif method == "tools/list":
        result = {"tools": []}
    elif method == "ping":
        result = {}
    else:
        body = json.dumps({"jsonrpc": "2.0", "id": rid,
                           "error": {"code": -32601, "message": f"method not found: {method}"}}).encode()
        return 200, {"Content-Type": "application/json"}, body
    body = json.dumps({"jsonrpc": "2.0", "id": rid, "result": result}).encode()
    return 200, {"Content-Type": "application/json", "Mcp-Session-Id": "mock-session-1"}, body


def http_route(method: str, path: str, query: str, headers: dict, body: bytes):
    """Returns (status, content_type, body_bytes, extra_headers)."""
    clean = path.split("?")[0]
    httplog(f"{method} {path} len={len(body)}")
    if method == "GET" and clean.startswith("/pkg/"):
        return 200, "application/zip", PACKAGE, {}
    if clean.startswith("/api/mcp"):
        if method == "GET":
            return 405, "text/plain", b"no server-initiated stream", {}
        status, extra, resp = mcp_response(body)
        return status, extra.get("Content-Type", "application/json"), resp, extra
    if method == "POST" and clean.endswith("/package-url"):
        return 200, "application/json", json.dumps({
            "downloadUrl": f"http://{HOSTPORT}/pkg/{DISPATCH_ID}.zip",
            "expiresInSeconds": 600,
        }).encode(), {}
    if method == "POST" and clean.endswith("/artifacts"):
        fields, files = parse_multipart(body, headers.get("content-type", ""))
        metadata = []
        if fields.get("filesMetadata"):
            try:
                metadata = json.loads(fields["filesMetadata"])
            except Exception:
                metadata = []
        dispatch_dir = os.path.join(RECVDIR, str(DISPATCH_ID))
        os.makedirs(dispatch_dir, exist_ok=True)
        receipts = []
        for i, (fieldname, filename, data) in enumerate(files):
            rel = None
            if i < len(metadata) and isinstance(metadata[i], dict):
                rel = metadata[i].get("path")
            rel = rel or filename or f"file_{i}"
            safe = rel.replace("\\", "/").lstrip("/")
            dest = os.path.join(dispatch_dir, safe)
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            with open(dest, "wb") as f:
                f.write(data)
            httplog(f"ARTIFACT saved {safe} bytes={len(data)}")
            receipts.append({
                "index": i, "path": rel, "status": "ACCEPTED",
                "sizeBytes": len(data),
                "ossRef": f"mock://artifacts/{DISPATCH_ID}/{safe}",
                "remoteRef": f"mock://artifacts/{DISPATCH_ID}/{safe}",
            })
        return 200, "application/json", json.dumps({
            "remoteRef": f"mock/t/{TENANT_ID}/workitem/{WORKITEM_ID}/dispatch/{DISPATCH_ID}/",
            "files": receipts,
        }).encode(), {}
    if method == "GET" and clean.startswith("/api/daemon/executors/") and clean.endswith("/environment-variables"):
        return 200, "application/json", b'{"environmentVariables": {}}', {}
    if method == "POST" and clean.endswith("/checkpoint"):
        # DaemonCheckpointController contract: multipart file field
        # "checkpoint", query params checkpointSeq/purpose/resultId; the
        # receipt must echo checkpointSeq and the sha256 of the stored
        # archive bytes, or the daemon rejects it (receipt mismatch).
        qs = parse_qs(urlparse(path).query)
        fields, files = parse_multipart(body, headers.get("content-type", ""))
        # Spring @RequestParam binds query string AND multipart form fields;
        # the daemon sends these as form fields, so check both.
        def pick(name):
            v = (qs.get(name) or [None])[0]
            return v if v is not None else fields.get(name)
        try:
            seq = int(pick("checkpointSeq") or 0)
        except (TypeError, ValueError):
            seq = 0
        purpose = pick("purpose")
        result_id = pick("resultId")
        data = b""
        for fieldname, filename, fdata in files:
            if fieldname == "checkpoint":
                data = fdata
                break
        if not data and files:
            data = files[0][2]
        digest = hashlib.sha256(data).hexdigest()
        cdir = os.path.join(RECVDIR, str(DISPATCH_ID), "checkpoints")
        os.makedirs(cdir, exist_ok=True)
        with open(os.path.join(cdir, f"{seq}.bin"), "wb") as f:
            f.write(data)
        httplog(f"CHECKPOINT seq={seq} sha256={digest} bytes={len(data)} purpose={purpose}")
        resp = {"checkpointSeq": seq, "sha256": "sha256:" + digest,
                "sizeBytes": len(data)}
        if purpose == "COMPLETION":
            resp["purpose"] = "COMPLETION"
            resp["resultId"] = result_id
        return 200, "application/json", json.dumps(resp).encode(), {}
    if clean.startswith("/api/daemon/"):
        # usage / memory / misc daemon callbacks: accept & log.
        if body:
            httplog(f"  body: {body[:2000]!r}")
        if method == "GET":
            return 200, "application/json", b"{}", {}
        return 200, "application/json", b"{}", {}
    if method == "GET" and clean == "/":
        return 200, "text/plain", b"mock platform ok", {}
    httplog(f"UNHANDLED {method} {path}")
    return 404, "application/json", b'{"error":"not found"}', {}


# --------------------------------------------------------------------------
# WebSocket (RFC6455 server side)
# --------------------------------------------------------------------------

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

state = {
    "ws_writer": None,
    "ws_send_lock": asyncio.Lock(),
    "dispatched": False,
    "result": None,
}


async def ws_send_text(text: str):
    writer = state["ws_writer"]
    if writer is None:
        return
    data = text.encode()
    header = bytearray()
    header.append(0x81)
    if len(data) < 126:
        header.append(len(data))
    elif len(data) < 65536:
        header.append(126)
        header += struct.pack(">H", len(data))
    else:
        header.append(127)
        header += struct.pack(">Q", len(data))
    async with state["ws_send_lock"]:
        writer.write(bytes(header) + data)
        await writer.drain()
    wslog(f"SENT {text[:500]}")


async def handle_frame(fin, opcode, payload, writer):
    """Returns assembled (opcode, payload) for complete messages, else None."""
    if opcode == 0x9:  # ping -> pong
        header = bytearray([0x8A])
        if len(payload) < 126:
            header.append(len(payload))
        else:
            header.append(126)
            header += struct.pack(">H", len(payload))
        async with state["ws_send_lock"]:
            writer.write(bytes(header) + payload)
            await writer.drain()
        return None
    if opcode == 0x8:  # close
        try:
            writer.write(b"\x88\x00")
            await writer.drain()
        except Exception:
            pass
        raise ConnectionError("ws close frame")
    if opcode in (0x1, 0x2, 0x0):
        return opcode, payload
    return None


async def on_daemon_message(text: str):
    wslog(f"RECV {text[:4000]}")
    try:
        frame = json.loads(text)
    except Exception:
        return
    ftype = frame.get("type")
    if ftype == "HEARTBEAT" and not state["dispatched"]:
        state["dispatched"] = True
        wslog("Triggering TASK_DISPATCH after first HEARTBEAT")
        await ws_send_text(dispatch_frame())
    elif ftype == "TASK_RESULT":
        state["result"] = frame
        # Wire format per server DispatchResultCoordinator.acknowledgement():
        # disposition is what makes the daemon treat the result as terminal.
        ack = {"type": "TASK_RESULT_ACK", "dispatchId": frame.get("dispatchId"),
               "accepted": True, "resultProtocolVersion": 2,
               "resultId": frame.get("resultId"), "disposition": "ACCEPTED",
               "retryable": False, "reasonCode": None}
        await ws_send_text(json.dumps(ack))
        with open(os.path.join(LOGDIR, "RESULT.json"), "w") as f:
            json.dump(frame, f, indent=2)
    elif ftype == "TASK_PAUSED":
        ack = {"type": "TASK_RESULT_ACK", "dispatchId": frame.get("dispatchId"),
               "accepted": True, "pauseCheckpointConfirmed": True,
               "checkpointSeq": frame.get("checkpointSeq"),
               "checkpointSha256": frame.get("checkpointSha256")}
        await ws_send_text(json.dumps(ack))


async def ws_loop(reader, writer):
    state["ws_writer"] = writer
    wslog("WS connection established")
    frag_opcode = None
    frag_buf = bytearray()
    try:
        while True:
            head = await reader.readexactly(2)
            fin = head[0] & 0x80
            opcode = head[0] & 0x0F
            masked = head[1] & 0x80
            length = head[1] & 0x7F
            if length == 126:
                length = struct.unpack(">H", await reader.readexactly(2))[0]
            elif length == 127:
                length = struct.unpack(">Q", await reader.readexactly(8))[0]
            mask = await reader.readexactly(4) if masked else None
            payload = await reader.readexactly(length) if length else b""
            if mask:
                payload = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
            if opcode in (0x9, 0x8):
                await handle_frame(fin, opcode, payload, writer)
                continue
            if opcode in (0x1, 0x2):
                if fin:
                    await on_daemon_message(payload.decode("utf-8", "replace"))
                else:
                    frag_opcode, frag_buf = opcode, bytearray(payload)
            elif opcode == 0x0:
                frag_buf += payload
                if fin:
                    await on_daemon_message(bytes(frag_buf).decode("utf-8", "replace"))
                    frag_opcode, frag_buf = None, bytearray()
    except (ConnectionError, asyncio.IncompleteReadError) as e:
        wslog(f"WS closed: {e}")
    finally:
        if state["ws_writer"] is writer:
            state["ws_writer"] = None
        try:
            writer.close()
        except Exception:
            pass


async def handle_conn(reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
    try:
        raw = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), timeout=30)
    except Exception as e:
        httplog(f"conn read error: {e}")
        writer.close()
        return
    head_text = raw.decode("iso-8859-1")
    lines = head_text.split("\r\n")
    method, target, _ = lines[0].split(" ", 2)
    headers = {}
    for line in lines[1:]:
        if ":" in line:
            k, v = line.split(":", 1)
            headers[k.strip().lower()] = v.strip()
    path, _, query = target.partition("?")

    if headers.get("upgrade", "").lower() == "websocket":
        key = headers.get("sec-websocket-key", "")
        accept = base64.b64encode(hashlib.sha1((key + WS_GUID).encode()).digest()).decode()
        resp = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
        )
        writer.write(resp.encode())
        await writer.drain()
        wslog(f"WS upgrade ok target={target}")
        await ws_loop(reader, writer)
        return

    length = int(headers.get("content-length", "0") or "0")
    body = await reader.readexactly(length) if length else b""
    status, ctype, resp_body, extra = http_route(method, path, query, headers, body)
    reasons = {200: "OK", 202: "Accepted", 400: "Bad Request", 404: "Not Found", 405: "Method Not Allowed"}
    out = [f"HTTP/1.1 {status} {reasons.get(status, 'X')}",
           f"Content-Type: {ctype}", f"Content-Length: {len(resp_body)}"]
    for k, v in extra.items():
        if k.lower() != "content-type":
            out.append(f"{k}: {v}")
    out.append("Connection: close")
    writer.write(("\r\n".join(out) + "\r\n\r\n").encode() + resp_body)
    await writer.drain()
    writer.close()


async def main():
    server = await asyncio.start_server(handle_conn, "127.0.0.1", PORT)
    print(f"mock platform listening on {HOSTPORT} pkgSize={PKG_SIZE} md5={PKG_MD5} sha256={PKG_SHA256}", flush=True)
    wslog(f"mock platform start port={PORT} pkgSize={PKG_SIZE}")
    # Fallback dispatch trigger in case the daemon sends no heartbeat promptly.
    async def fallback():
        for _ in range(120):
            await asyncio.sleep(5)
            if state["ws_writer"] is not None and not state["dispatched"]:
                state["dispatched"] = True
                wslog("Triggering TASK_DISPATCH via fallback timer")
                await ws_send_text(dispatch_frame())
                return
    asyncio.create_task(fallback())
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    asyncio.run(main())
