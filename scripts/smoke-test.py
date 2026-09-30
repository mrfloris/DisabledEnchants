#!/usr/bin/env python3
"""Bounded startup, runtime-probe and clean-shutdown verification."""
import pathlib
import os
import selectors
import subprocess
import sys
import time

java, server, fixture_arg = sys.argv[1:]
fixture = pathlib.Path(fixture_arg)
print(f"Fixture: {fixture}", flush=True)
with (fixture / "smoke.log").open("w") as log:
    process = subprocess.Popen(
        [java, "-Xms256M", "-Xmx1G", "-jar", server, "--nogui"],
        cwd=fixture,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        bufsize=0,
    )
    ready = False
    passed = False
    failed = False
    stopped = False
    deadline = time.monotonic() + 300
    selector = selectors.DefaultSelector()
    selector.register(process.stdout, selectors.EVENT_READ)
    pending = b""
    try:
        while time.monotonic() < deadline:
            events = selector.select(timeout=1)
            for key, _ in events:
                chunk = os.read(key.fileobj.fileno(), 65536)
                if not chunk:
                    selector.unregister(key.fileobj)
                    continue
                pending += chunk
                while b"\n" in pending:
                    raw_line, pending = pending.split(b"\n", 1)
                    line = raw_line.decode("utf-8", errors="replace")
                    log.write(line + "\n")
                    log.flush()
                    if any(token in line for token in ("DisabledEnchants", "Done (", "ERROR", "Exception", "Stopping server", "All dimensions are saved")):
                        print(line, flush=True)
                    ready |= "Done (" in line
                    passed |= "DISABLED_ENCHANTS_RUNTIME_PASS" in line
                    failed |= "DISABLED_ENCHANTS_RUNTIME_FAIL" in line
                    failed |= "Error occurred while enabling DisabledEnchants" in line
                    failed |= "Could not pass event" in line and "DisabledEnchants" in line
                    if (passed or failed) and not stopped:
                        process.stdin.write(b"stop\n")
                        process.stdin.flush()
                        stopped = True
                        deadline = time.monotonic() + 60
            if process.poll() is not None and not selector.get_map():
                break
        if process.poll() is None:
            if not stopped:
                process.stdin.write(b"stop\n")
                process.stdin.flush()
            try:
                process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                process.terminate()
                process.wait(timeout=10)
            raise RuntimeError(f"Runtime smoke test timed out; inspect {fixture / 'smoke.log'}")
    finally:
        selector.close()
        if process.poll() is None:
            process.kill()
            process.wait()

contents = (fixture / "smoke.log").read_text()
if not ready or not passed or failed or process.returncode != 0:
    raise SystemExit(f"Runtime smoke test failed (ready={ready}, pass={passed}, failed={failed}, exit={process.returncode}); {fixture / 'smoke.log'}")
if "Disabling DisabledEnchants v" not in contents or "Stopping server" not in contents:
    raise SystemExit(f"Clean plugin/server shutdown missing; {fixture / 'smoke.log'}")
print(f"PASS: startup, runtime checks and shutdown; {fixture / 'smoke.log'}", flush=True)
