"""Validate a signed Model Studio ARM64 release before installing or replacing it."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ABI = "arm64-v8a"
LIBS = {"android-shmem", "device_ctl", "proot", "proot_loader", "studio_guest", "studio_pty", "talloc", "termux_sh", "xdg_open"}


def require(success, message):
    if not success:
        raise ValueError(message)


def check_elf(blob, name):
    require(blob[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H", blob, 18)[0] == 183, name)
    offset, = struct.unpack_from("<Q", blob, 32)
    size, count = struct.unpack_from("<HH", blob, 54)
    require(size >= 56 and offset + size * count <= len(blob), name)
    loads = 0
    for i in range(count):
        kind, _, pos, vaddr, _, length, _, align = struct.unpack_from("<II6Q", blob, offset + size * i)
        if kind == 1:
            loads += 1
            require(align >= 16384 and (vaddr - pos) % 16384 == 0 and pos + length <= len(blob), name)
    require(loads > 0, name)


def check_contents(path, light):
    with zipfile.ZipFile(path) as archive:
        names = set(archive.namelist())
        require(len(names) == len(archive.infolist()) and archive.testzip() is None, "ZIP integrity")
        require(not any(n.endswith(("libagy.so", ".gguf", "agy-test.json", "agy-test.tgz")) for n in names),
                "Unexpected provider or test fixture")
        native = sorted(n for n in names if n.endswith(".so"))
        require(all(n.startswith(f"lib/{ABI}/") for n in native), "Unexpected ABI")
        require(all(f"lib/{ABI}/lib{name}.so" in names for name in LIBS), "Missing native helper")
        for name in native:
            check_elf(archive.read(name), name)
        for part in ("dexopt/baseline.prof", "dexopt/baseline.profm", "math/katex.min.js", "math/katex.min.css",
                     "desktop.html", "pty/index.html", "i18n/de.json", "i18n/es.json", "i18n/zh.json", "i18n/en.json"):
            require(archive.getinfo("assets/" + part).file_size > 0, part)
        require(any(n.startswith("assets/math/fonts/") and n.endswith(".woff2") for n in names), "Missing math fonts")
        pins = (ROOT / "docs/runtime-sha256.txt").read_text(encoding="utf-8").splitlines()
        for filename in ("termux-bootstrap-aarch64.zip", "ubuntu-arm64.tgz"):
            name = "assets/" + filename
            require((name in names) != light, name)
            if not light:
                expected = next(row.split()[0] for row in pins if row.endswith("/" + name))
                require(hashlib.sha256(archive.read(name)).hexdigest() == expected, name)
        return native


def run(*args):
    return subprocess.check_output(args, encoding="utf-8", errors="replace")


def verify(apk, tools, cert, light=False):
    exe = ".exe" if os.name == "nt" else ""
    java = Path(os.environ["JAVA_HOME"]) / "bin" / ("java" + exe) if "JAVA_HOME" in os.environ else "java"
    signed = run(java, "-jar", tools / "lib/apksigner.jar", "verify", "--verbose", "--print-certs", apk)
    fingerprints = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]+)$", signed, re.MULTILINE)
    require([s.lower() for s in fingerprints] == [cert.lower()], "Signing certificate mismatch")
    require("Verified using v2 scheme (APK Signature Scheme v2): true" in signed, "Missing APK Signature Scheme v2")
    run(tools / ("zipalign" + exe), "-c", "-P", "16", "4", apk)
    info = run(tools / ("aapt" + exe), "dump", "badging", apk)
    require("package: name='com.modelstudio.mobile'" in info and "application-debuggable" not in info, "App identity")
    require("sdkVersion:'26'" in info and "targetSdkVersion:'28'" in info, "SDK levels")
    gradle = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
    code = re.search(r"versionCode\s*=\s*(\d+)", gradle).group(1)
    version = re.search(r'versionName\s*=\s*"([^"]+)"', gradle).group(1)
    require(f"versionCode='{code}'" in info and f"versionName='{version}'" in info, "Product version")
    libraries = check_contents(apk, light)
    return dict(filename="Model-Studio-arm64.apk", applicationId="com.modelstudio.mobile",
                versionName=version, versionCode=int(code), channel="release", abi=ABI,
                minSdk=26, targetSdk=28, bundledArchives=not light, size=apk.stat().st_size,
                sha256=hashlib.sha256(apk.read_bytes()).hexdigest(), signerSha256=cert.lower(),
                aligned16KiB=libraries)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--certificate-sha256", required=True)
    parser.add_argument("--light", action="store_true")
    parser.add_argument("--build-tools", type=Path)
    args = parser.parse_args()
    build_tools = args.build_tools or Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"
    result = verify(args.apk, build_tools, args.certificate_sha256, args.light)
    print(json.dumps(result, indent=2))
