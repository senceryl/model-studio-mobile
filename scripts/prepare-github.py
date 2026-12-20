"""Export reviewed source paths only. No Git history, signing data or vendored runtimes."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / "Model-Studio-source.zip"
FILES = [
    ".gitignore", "LICENSE", "SECURITY.md", "THIRD_PARTY_NOTICES.md", ".github/workflows/ci.yml",
    "README.md", "docs/README.tr.md", "docs/README.zh.md",
    "docs/RUNTIMES.md", "docs/runtime-sha256.txt", "assets/model-studio-logo.png",
    "scripts/prepare-github.py", "scripts/check-public-tree.py",
    "android/build.gradle.kts", "android/settings.gradle.kts", "android/gradle.properties",
    "android/gradlew", "android/gradle/wrapper/gradle-wrapper.jar",
    "android/gradle/wrapper/gradle-wrapper.properties", "android/app/build.gradle.kts",
    "android/app/src/main/AndroidManifest.xml", "android/app/src/main/assets/i18n/en.json",
    "android/app/src/main/assets/i18n/zh.json", "android/native_helpers/build_native_helpers.sh",
]
GLOBS = ["docs/screenshots/*.png", "android/native_helpers/*.c", "android/app/src/main/res/**/*.xml",
         "android/app/src/main/res/**/*.png", "android/app/src/main/java/**/*.kt",
         "android/app/src/test/java/**/*.kt"]
SENSITIVE = re.compile(
    r"-----BEGIN [A-Z ]*PRIVATE KEY-----[ \t]*\n|(?:ghp_|sk-proj-|AIza)[a-zA-Z0-9_-]{26,}"
    r"|(?:storePassword|keyPassword)\s*=\s*[\"']|AKIA[A-Z0-9]{16}"
    r"|[A-Za-z]:[\\/]Users[\\/]", re.IGNORECASE,
)


def export():
    paths = {ROOT / path for path in FILES}
    for pattern in GLOBS:
        paths.update(ROOT.glob(pattern))
    with TemporaryDirectory(dir=ROOT) as temp:
        stage = Path(temp) / "source"
        for src in sorted(paths):
            if src.resolve() != src or not src.is_file():
                raise ValueError(f"Missing or linked input: {src.name}")
            target = stage / src.relative_to(ROOT)
            if src.suffix not in {".jar", ".png"} and SENSITIVE.search(src.read_text(encoding="utf-8")):
                raise ValueError(f"Review potential private data in {src.relative_to(ROOT)}")
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, target)
        subprocess.run([sys.executable, ROOT / "scripts/check-public-tree.py", stage], check=True)
        candidate = Path(temp) / DEST.name
        with ZipFile(candidate, "w", compression=ZIP_DEFLATED) as archive:
            for src in sorted(paths):
                rel = src.relative_to(ROOT)
                archive.write(stage / rel, rel.as_posix())
        with ZipFile(candidate) as archive:
            if archive.testzip() or len(archive.namelist()) != len(paths):
                raise ValueError("Invalid source archive")
        candidate.replace(DEST)
        print(f"{DEST.name} ready with {len(paths)} files")


if __name__ == "__main__":
    export()
