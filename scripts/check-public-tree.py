#!/usr/bin/env python3
"""Check a source tree before GitHub publication.

Only directory entries and file metadata are inspected; file contents are
never opened and no network access is performed.

Usage:
    python scripts/check-public-tree.py [directory]

Exit status: 0 if clean, 1 if findings, 2 for invalid input or scan errors.
"""

import argparse
import os
import stat
import sys
from typing import List, Optional, Tuple

MAX_MIB = 100
MIB = 1024 * 1024
MAX_FILE_BYTES = MAX_MIB * MIB

Finding = Tuple[str, str, str]

_VCS_DIR_NAMES = {".git", ".hg", ".svn"}

_IDE_DIR_NAMES = {".fleet", ".idea", ".settings", ".vscode"}

_PRIVATE_DIR_NAMES = {".aws", ".docker", ".gnupg", ".kube", ".ssh"}

_GENERATED_DIR_NAMES = {
    ".angular",
    ".astro",
    ".cache",
    ".cxx",
    ".dart_tool",
    ".externalnativebuild",
    ".gradle",
    ".hypothesis",
    ".ipynb_checkpoints",
    ".kotlin",
    ".mypy_cache",
    ".next",
    ".nox",
    ".nuxt",
    ".nyc_output",
    ".parcel-cache",
    ".pytest_cache",
    ".ruff_cache",
    ".sass-cache",
    ".serverless",
    ".svelte-kit",
    ".terraform",
    ".tox",
    ".turbo",
    ".venv",
    "__pycache__",
    "bower_components",
    "build",
    "coverage",
    "deriveddata",
    "dist",
    "htmlcov",
    "jspm_packages",
    "lcov-report",
    "node_modules",
    "out",
    "pods",
    "target",
    "venv",
    "virtualenv",
}

_FILE_NAME_REASONS = {
    ".coverage": "coverage artifact",
    ".ds_store": "OS metadata file",
    ".eslintcache": "tool cache file",
    ".git-credentials": "credential file",
    ".netrc": "credential file",
    ".npmrc": "credential/config file",
    ".pypirc": "credential file",
    ".stylelintcache": "tool cache file",
    "_netrc": "credential file",
    "agconnect-services.json": "service configuration",
    "auth.json": "credential file",
    "cookies.txt": "session/credential file",
    "credentials.json": "credential file",
    "desktop.ini": "OS metadata file",
    "google-services.json": "service configuration",
    "googleservice-info.plist": "service configuration",
    "key.properties": "signing configuration",
    "keystore.properties": "signing configuration",
    "local.properties": "local machine configuration",
    "secrets.json": "secret file",
    "secrets.properties": "secret file",
    "secrets.yaml": "secret file",
    "secrets.yml": "secret file",
    "signing.properties": "signing configuration",
    "thumbs.db": "OS metadata file",
    "token.json": "credential file",
}

_SUFFIX_REASONS = {
    "~": "editor backup file",
    ".aab": "Android app bundle artifact",
    ".ap_": "Android build artifact",
    ".apk": "Android package artifact",
    ".appimage": "generated executable",
    ".bak": "backup artifact",
    ".class": "compiled Java artifact",
    ".deb": "installer package",
    ".dex": "compiled Android artifact",
    ".dmg": "installer package",
    ".ear": "generated Java archive",
    ".exe": "generated executable",
    ".hprof": "heap dump",
    ".iml": "IDE metadata",
    ".ipa": "iOS package artifact",
    ".jks": "keystore",
    ".kdbx": "password database",
    ".key": "private key",
    ".keystore": "keystore",
    ".la": "libtool archive",
    ".lo": "compiled object file",
    ".log": "log file",
    ".mobileprovision": "signing profile",
    ".msi": "installer package",
    ".nupkg": "generated package artifact",
    ".o": "compiled object file",
    ".obj": "compiled object file",
    ".orig": "merge/backup artifact",
    ".p12": "private key/certificate bundle",
    ".p8": "private key",
    ".pem": "key/certificate material",
    ".pfx": "private key/certificate bundle",
    ".pkg": "installer package",
    ".pkcs12": "private key/certificate bundle",
    ".ppk": "private key",
    ".pyc": "compiled Python artifact",
    ".pyo": "compiled Python artifact",
    ".rej": "patch reject artifact",
    ".rpm": "installer package",
    ".swo": "editor swap file",
    ".swp": "editor swap file",
    ".tfstate": "Terraform state",
    ".tsbuildinfo": "TypeScript build info",
    ".war": "generated Java archive",
}

_SUFFIXES_LONGEST_FIRST = sorted(_SUFFIX_REASONS, key=len, reverse=True)

_SAFE_ENV_SUFFIXES = (".defaults", ".dist", ".example", ".sample", ".template")

_SSH_PRIVATE_KEY_BASENAMES = (
    "id_dsa",
    "id_ecdsa",
    "id_ecdsa_sk",
    "id_ed25519",
    "id_ed25519_sk",
    "id_rsa",
)


def _configure_console() -> None:
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is not None:
            try:
                reconfigure(errors="backslashreplace")
            except (AttributeError, ValueError):
                pass


def _forbidden_dir_reason(name: str) -> Optional[str]:
    key = name.casefold()
    if key in _IDE_DIR_NAMES:
        return "IDE metadata directory"
    if key in _PRIVATE_DIR_NAMES:
        return "private credential directory"
    if key.endswith(".egg-info"):
        return "generated Python package metadata"
    if key in _GENERATED_DIR_NAMES:
        return "generated/cache/dependency directory"
    return None


def _is_env_file(key: str) -> bool:
    if not (key == ".env" or key.startswith(".env.") or key.endswith(".env")):
        return False
    return not key.endswith(_SAFE_ENV_SUFFIXES)


def _is_ssh_private_key_name(key: str) -> bool:
    if key.endswith(".pub"):
        return False
    return any(
        key == base or key.startswith(base + ".")
        for base in _SSH_PRIVATE_KEY_BASENAMES
    )


def _forbidden_file_reason(name: str) -> Optional[str]:
    key = name.casefold()
    reason = _FILE_NAME_REASONS.get(key)
    if reason is not None:
        return reason
    if _is_env_file(key):
        return "private environment file"
    if _is_ssh_private_key_name(key):
        return "SSH private key"
    for suffix in _SUFFIXES_LONGEST_FIRST:
        if key.endswith(suffix):
            return _SUFFIX_REASONS[suffix]
    return None


def _relative_posix(path: str, root: str) -> str:
    relative = os.path.relpath(path, root)
    if os.altsep:
        relative = relative.replace(os.altsep, "/")
    return relative.replace(os.sep, "/")


def _scan(root: str) -> Tuple[List[Finding], List[str]]:
    findings: List[Finding] = []
    errors: List[str] = []
    stack = [root]

    while stack:
        directory = stack.pop()
        try:
            with os.scandir(directory) as iterator:
                entries = sorted(
                    iterator, key=lambda item: (item.name.casefold(), item.name)
                )
        except OSError as exc:
            errors.append(f"{_relative_posix(directory, root)}: {exc}")
            continue

        child_directories: List[str] = []
        for entry in entries:
            relative = _relative_posix(entry.path, root)
            try:
                metadata = entry.stat(follow_symlinks=False)
            except OSError as exc:
                errors.append(f"{relative}: {exc}")
                continue

            mode = metadata.st_mode
            if stat.S_ISDIR(mode):
                if entry.name.casefold() in _VCS_DIR_NAMES:
                    continue
                reason = _forbidden_dir_reason(entry.name)
                if reason is not None:
                    findings.append((relative, "FORBIDDEN", reason))
                    continue
                child_directories.append(entry.path)
                continue

            reason = _forbidden_file_reason(entry.name)
            if reason is not None:
                findings.append((relative, "FORBIDDEN", reason))

            if stat.S_ISREG(mode) and metadata.st_size > MAX_FILE_BYTES:
                detail = (
                    f"{metadata.st_size} bytes exceeds {MAX_MIB} MiB "
                    f"({MAX_FILE_BYTES} bytes)"
                )
                findings.append((relative, "TOO_LARGE", detail))

        stack.extend(reversed(child_directories))

    findings.sort(key=lambda item: (item[0], item[1]))
    errors.sort()
    return findings, errors


def _parse_args(argv: Optional[List[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Check a source tree for common forbidden generated/private paths "
            "and regular files larger than 100 MiB."
        )
    )
    parser.add_argument(
        "directory",
        nargs="?",
        default=".",
        help="directory to scan (default: current directory)",
    )
    return parser.parse_args(argv)


def main(argv: Optional[List[str]] = None) -> int:
    _configure_console()
    args = _parse_args(argv)
    root = os.path.abspath(args.directory)

    if not os.path.exists(root):
        print(f"error: directory does not exist: {args.directory}", file=sys.stderr)
        return 2
    if not os.path.isdir(root):
        print(f"error: not a directory: {args.directory}", file=sys.stderr)
        return 2

    findings, errors = _scan(root)

    for relative, kind, detail in findings:
        print(f"{kind}\t{relative}\t{detail}")
    for error in errors:
        print(f"ERROR\t{error}", file=sys.stderr)

    if errors:
        print(f"SCAN_INCOMPLETE: {len(errors)} error(s) encountered.", file=sys.stderr)
        return 2
    if findings:
        print(f"FAILED: {len(findings)} issue(s) found.")
        return 1
    print("OK: no forbidden paths or files over 100 MiB.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
