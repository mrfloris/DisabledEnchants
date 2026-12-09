#!/usr/bin/env python3
"""Download an exact official Paper test build and verify its SHA-256 checksum."""
import argparse
import hashlib
import json
import pathlib
import re
import shutil
import tempfile
import urllib.parse
import urllib.request

parser = argparse.ArgumentParser(description=__doc__)
default_builds = {"26.2": 129, "26.3": 140, "26.4": 53}
parser.add_argument("version", choices=default_builds)
parser.add_argument("build", nargs="?", type=int, help="Defaults to 129 for 26.2, 140 for 26.3, and 53 for 26.4")
parser.add_argument("--allow-beta", action="store_true", help="Explicitly permit a beta build for isolated compatibility testing")
parser.add_argument("--allow-alpha", action="store_true", help="Explicitly permit an alpha build for isolated compatibility testing")
args = parser.parse_args()
build = args.build if args.build is not None else default_builds[args.version]
if build < 1:
    parser.error("build must be positive")

user_agent = "DisabledEnchants-test-helper/1.1.0 (https://github.com/mrfloris/DisabledEnchants)"
metadata_url = f"https://fill.papermc.io/v3/projects/paper/versions/{args.version}/builds/{build}"
request = urllib.request.Request(metadata_url, headers={"User-Agent": user_agent})
with urllib.request.urlopen(request, timeout=30) as response:
    metadata = json.load(response)
if metadata["id"] != build:
    raise SystemExit("Official metadata returned a different build")
channel = metadata["channel"]
if channel == "BETA" and not args.allow_beta:
    raise SystemExit("Build channel is BETA. Pass --allow-beta for an isolated beta test.")
if channel == "ALPHA" and not args.allow_alpha:
    raise SystemExit("Build channel is ALPHA. Pass --allow-alpha for an isolated alpha test.")
if channel not in {"STABLE", "BETA", "ALPHA"}:
    raise SystemExit(f"Unsupported build channel: {channel}")
download = metadata["downloads"]["server:default"]
checksum = download["checksums"]["sha256"]
if not re.fullmatch(r"[0-9a-f]{64}", checksum):
    raise SystemExit("Official metadata contains an invalid SHA-256 checksum")
url = urllib.parse.urlsplit(download["url"])
if url.scheme != "https" or url.hostname != "fill-data.papermc.io":
    raise SystemExit("Official metadata contains an unexpected download host")

root = pathlib.Path(__file__).resolve().parent.parent
cache = root / "Paper-26.4" if args.version == "26.4" else root / ".scratch" / "paper"
cache.mkdir(parents=True, exist_ok=True)
destination = cache / f"paper-{args.version}-{build}.jar"

def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

if destination.is_file() and sha256(destination) == checksum:
    print(f"Verified cached Paper {args.version} build {build} ({channel}): {destination}")
else:
    print(f"Downloading Paper {args.version} build {build} ({channel})", flush=True)
    request = urllib.request.Request(download["url"], headers={"User-Agent": user_agent})
    with tempfile.TemporaryDirectory(prefix="download-", dir=cache) as temporary:
        candidate = pathlib.Path(temporary) / "server.jar"
        with urllib.request.urlopen(request, timeout=60) as response, candidate.open("wb") as stream:
            shutil.copyfileobj(response, stream)
        if sha256(candidate) != checksum:
            raise SystemExit("Paper download failed SHA-256 verification; no server jar was installed")
        candidate.replace(destination)
    print(f"Verified SHA-256 {checksum}: {destination}")
