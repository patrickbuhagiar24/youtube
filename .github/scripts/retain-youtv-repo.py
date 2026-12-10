#!/usr/bin/env python3
"""Copy the live Youtv F-Droid repository into a new Pages deployment.

Used when the optional signed Youtv build is unavailable. The APKs and indexes
remain byte-for-byte unchanged so a deployment without a new signed APK cannot
remove the repository that Flicky users have already configured.
"""

from __future__ import annotations

import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen
import zipfile

DEFAULT_REPO_URL = "https://patrickbuhagiar24.github.io/youtube/fdroid/repo"
DEFAULT_FINGERPRINT_URL = (
    "https://patrickbuhagiar24.github.io/youtube/fdroid/repo-key-fingerprint.txt"
)
APP_ID = "com.patrickbuhagiar.youtv"
MAX_INDEX_BYTES = 10 * 1024 * 1024
MAX_ASSET_BYTES = 256 * 1024 * 1024


def fetch(url: str, *, allow_missing: bool = False) -> bytes | None:
    """Fetch a Pages file, retrying transient failures but not masking 404s."""
    request = Request(url, headers={"Cache-Control": "no-cache"})
    for attempt in range(3):
        try:
            with urlopen(request, timeout=30) as response:
                if response.status != 200:
                    raise RuntimeError(f"Unexpected HTTP {response.status} for {url}")
                data = response.read(MAX_ASSET_BYTES + 1)
                if len(data) > MAX_ASSET_BYTES:
                    raise RuntimeError(f"Refusing oversized response from {url}")
                return data
        except HTTPError as exc:
            if exc.code == 404 and allow_missing:
                return None
            if exc.code < 500 or attempt == 2:
                raise RuntimeError(f"HTTP {exc.code} while fetching {url}") from exc
        except (TimeoutError, URLError) as exc:
            if attempt == 2:
                raise RuntimeError(f"Could not fetch {url}: {exc}") from exc
        time.sleep(2**attempt)
    raise RuntimeError(f"Could not fetch {url}")


def write_output(key: str, value: str) -> None:
    print(f"{key}={value}")
    output_path = os.environ.get("GITHUB_OUTPUT")
    if output_path:
        with open(output_path, "a", encoding="utf-8") as output:
            output.write(f"{key}={value}\n")


def read_signed_json(jar_bytes: bytes, filename: str) -> bytes:
    """Read a JSON member from a JAR that has a Java signature envelope."""
    try:
        with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
            names = [name.upper() for name in jar.namelist()]
            has_signature_file = any(name.startswith("META-INF/") and name.endswith(".SF") for name in names)
            has_signature_block = any(
                name.startswith("META-INF/") and name.endswith((".RSA", ".DSA", ".EC"))
                for name in names
            )
            if not has_signature_file or not has_signature_block:
                raise RuntimeError(f"The published {filename} JAR is not signed.")
            return jar.read(filename)
    except (zipfile.BadZipFile, KeyError) as exc:
        raise RuntimeError(f"Could not read {filename} from its signed JAR.") from exc


def asset_entries(value: object) -> dict[str, tuple[int, str]]:
    """Collect F-Droid v2 file entries, rejecting unsafe or ambiguous paths."""
    found: dict[str, tuple[int, str]] = {}

    def visit(item: object) -> None:
        if isinstance(item, dict):
            name = item.get("name")
            if isinstance(name, str) and name.startswith("/"):
                relative = name[1:]
                path = PurePosixPath(relative)
                if (
                    not relative
                    or "\\" in relative
                    or path.is_absolute()
                    or any(part in ("", ".", "..") for part in relative.split("/"))
                ):
                    raise RuntimeError(f"Unsafe path in F-Droid index: {name!r}")
                size = item.get("size")
                digest = item.get("sha256")
                if not isinstance(size, int) or size < 0 or size > MAX_ASSET_BYTES:
                    raise RuntimeError(f"Invalid file size for F-Droid asset {name!r}")
                if not isinstance(digest, str) or not re.fullmatch(
                    r"[a-fA-F0-9]{64}", digest
                ):
                    raise RuntimeError(f"Invalid SHA-256 for F-Droid asset {name!r}")
                normalized = path.as_posix()
                record = (size, digest.lower())
                if normalized in found and found[normalized] != record:
                    raise RuntimeError(f"Conflicting F-Droid index entries for {name!r}")
                found[normalized] = record
            for child in item.values():
                visit(child)
        elif isinstance(item, list):
            for child in item:
                visit(child)

    visit(value)
    return found


def main() -> int:
    if len(sys.argv) != 2:
        raise SystemExit(f"Usage: {sys.argv[0]} DESTINATION")

    repo_url = os.environ.get("YOUTV_REPO_URL", DEFAULT_REPO_URL).rstrip("/")
    fingerprint_url = os.environ.get(
        "YOUTV_FINGERPRINT_URL", DEFAULT_FINGERPRINT_URL
    )
    destination = Path(sys.argv[1])
    repo_dir = destination / "repo"
    cache_bust = str(int(time.time()))

    v2_url = f"{repo_url}/index-v2.json?cb={cache_bust}"
    v1_url = f"{repo_url}/index-v1.jar?cb={cache_bust}"
    index_v2_bytes = fetch(v2_url, allow_missing=True)
    index_v1_jar = fetch(v1_url, allow_missing=True)

    if index_v2_bytes is None and index_v1_jar is None:
        print("No published Youtv F-Droid repository exists yet; nothing to retain.")
        write_output("available", "false")
        return 0
    if index_v2_bytes is None or index_v1_jar is None:
        raise RuntimeError("The published Youtv repository is incomplete (v1/v2 index mismatch).")
    if not index_v1_jar:
        raise RuntimeError("The published Youtv v1 index is empty.")
    if len(index_v2_bytes) > MAX_INDEX_BYTES:
        raise RuntimeError("Refusing an oversized F-Droid v2 index.")

    index_v2 = json.loads(index_v2_bytes)
    packages = index_v2.get("packages")
    app = packages.get(APP_ID) if isinstance(packages, dict) else None
    if not isinstance(app, dict) or not isinstance(app.get("versions"), dict) or not app["versions"]:
        raise RuntimeError(f"The published F-Droid index does not contain {APP_ID}.")

    v1_json_bytes = read_signed_json(index_v1_jar, "index-v1.json")
    index_v1 = json.loads(v1_json_bytes)
    v1_packages = index_v1.get("packages", {}).get(APP_ID, [])
    if not isinstance(v1_packages, list) or not v1_packages:
        raise RuntimeError(f"The published F-Droid v1 index does not contain {APP_ID}.")

    entry_jar = fetch(f"{repo_url}/entry.jar?cb={cache_bust}")
    if not entry_jar:
        raise RuntimeError("The published Youtv entry.jar is empty.")
    entry_json_bytes = read_signed_json(entry_jar, "entry.json")
    entry = json.loads(entry_json_bytes)
    signed_index = entry.get("index", {})
    if (
        signed_index.get("name") != "/index-v2.json"
        or signed_index.get("size") != len(index_v2_bytes)
        or signed_index.get("sha256") != hashlib.sha256(index_v2_bytes).hexdigest()
    ):
        raise RuntimeError("The published F-Droid v2 index does not match signed entry.jar.")

    fingerprint_bytes = fetch(f"{fingerprint_url}?cb={cache_bust}", allow_missing=True)
    if fingerprint_bytes is None:
        raise RuntimeError("The published Youtv signing fingerprint is missing.")
    fingerprint = fingerprint_bytes.decode("ascii").strip().upper()
    if not re.fullmatch(r"[A-F0-9]{64}", fingerprint):
        raise RuntimeError("The published Youtv signing fingerprint is malformed.")

    destination.mkdir(parents=True, exist_ok=True)
    repo_dir.mkdir(parents=True, exist_ok=True)
    (repo_dir / "index-v1.jar").write_bytes(index_v1_jar)
    (repo_dir / "index-v1.json").write_bytes(v1_json_bytes)
    (repo_dir / "index-v2.json").write_bytes(index_v2_bytes)
    (repo_dir / "entry.jar").write_bytes(entry_jar)
    (repo_dir / "entry.json").write_bytes(entry_json_bytes)

    assets = asset_entries(index_v2)
    if not assets:
        raise RuntimeError("No downloadable files were referenced by the F-Droid index.")
    for relative_name, (expected_size, expected_sha256) in sorted(assets.items()):
        encoded_name = quote(relative_name, safe="/-._~")
        contents = fetch(f"{repo_url}/{encoded_name}?cb={cache_bust}")
        if len(contents or b"") != expected_size:
            raise RuntimeError(f"Unexpected size for retained F-Droid asset {relative_name!r}.")
        if hashlib.sha256(contents or b"").hexdigest() != expected_sha256:
            raise RuntimeError(f"SHA-256 mismatch for retained F-Droid asset {relative_name!r}.")
        target = repo_dir.joinpath(*PurePosixPath(relative_name).parts)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(contents or b"")

    (destination / "repo-key-fingerprint.txt").write_text(
        fingerprint + "\n", encoding="ascii"
    )
    write_output("available", "true")
    print(f"Retained {len(assets)} verified F-Droid asset(s) from the current Pages site.")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:  # keep output readable and neutralize newlines from remote paths
        message = " ".join(str(exc).splitlines())
        print(f"F-Droid repository retention failed: {message}", file=sys.stderr)
        raise SystemExit(1)
