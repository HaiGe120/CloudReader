#!/usr/bin/env python3
"""Exercise the actual jpackage launcher/runtime, not the build host's full JDK."""
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time


def run_with_demo(launcher, python, smoke, output):
    # Never touch a local pairing file or an existing MCP host. The demo runs over stdio
    # with a short-lived credential and the packaged app's isolated runtime-check library.
    with tempfile.TemporaryDirectory(prefix="cloudreader-mcp-check-") as folder:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = str(sock.getsockname()[1])
        token = secrets.token_urlsafe(32)
        secret = Path(folder) / "token"
        secret.touch(mode=0o600)
        secret.write_text(token, encoding="ascii")
        log = Path(folder) / "client.log"
        command = [python, "-B", smoke, "--token-file", str(secret), "--port", port, "--demo", "--round-trip", "--wait", "120"]
        child_env = {k: v for k, v in os.environ.items() if not k.startswith("CLOUDREADER_")}
        with log.open("wb") as out, subprocess.Popen(command, stdout=out, env=child_env) as client:
            try:
                deadline = time.monotonic() + 40
                while "READY" not in log.read_text(encoding="utf-8").splitlines():
                    if client.poll() is not None or time.monotonic() >= deadline:
                        raise RuntimeError("Isolated MCP smoke client failed to start")
                    time.sleep(0.1)
                app_env = dict(os.environ, CLOUDREADER_CHECK_MCP_TOKEN=token, CLOUDREADER_CHECK_MCP_PORT=port)
                subprocess.run(launcher, env=app_env, check=True, timeout=180)
                if client.wait(timeout=15) != 0 or "PASS " not in log.read_text(encoding="utf-8"):
                    raise RuntimeError("MCP demo did not finish successfully")
            finally:
                if client.poll() is None:
                    client.kill()
        (output / "agent-control.log").write_text(log.read_text(encoding="utf-8"), encoding="utf-8")


root = Path(sys.argv[1])
output = Path(sys.argv[2]).resolve()
names = {"CloudReader", "CloudReader.exe"}
launchers = [p for p in root.rglob("*") if p.is_file() and p.name in names]
if len(launchers) != 1:
    raise SystemExit(f"Expected one packaged launcher, found {launchers}")
launcher = [str(launchers[0].resolve()), "--runtime-check", str(output)]
python = os.environ.get("CLOUDREADER_MCP_PYTHON")
smoke = os.environ.get("CLOUDREADER_MCP_SMOKE")
if python and smoke:
    run_with_demo(launcher, python, smoke, output)
elif python or smoke:
    raise SystemExit("Both MCP smoke inputs are required.")
else:
    subprocess.run(launcher, check=True, timeout=150)
proof = json.loads((output / "runtime-check.json").read_text())
if not all(proof.get(k) is True for k in ("pdfRender", "webkitLoad", "webkitPageTurn", "sharedLibraryUI", "readingControls", "lightSettingsUI", "darkSettingsUI", "isolatedLibrary")):
    raise SystemExit("Packaged runtime verification failed")
if python and proof.get("agentControl") is not True:
    raise SystemExit("Packaged MCP verification failed")
if os.environ.get("CLOUDREADER_REQUIRE_GOOGLE_DEFAULTS") == "1" and proof.get("googleDefaultsConfigured") is not True:
    raise SystemExit("The official desktop build is missing its Google configuration")
print("Bundled runtime: library, reader controls, light and dark settings, PDF rendering and WebKit page turns passed in an isolated library.")
