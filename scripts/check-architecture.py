"""Fail CI when extracted Kotlin components regain UI dependencies or violate code invariants."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
app = root / "android/app/src/main/java/com/modelstudio/mobile"
engine = root / "android/engine/src/main/kotlin"
errors = []


def iter_code_lines(folder, exceptions=()):
    files = sorted(folder.rglob("*.kt"))
    if not files:
        raise SystemExit(f"No Kotlin sources in {folder}")
    for path in files:
        if path.name in exceptions:
            continue
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            stripped = line.lstrip()
            if stripped.startswith(("//", "/*", "*")):
                continue
            yield path, number, line


def check(folder, pattern, label, exceptions=()):
    for path, number, line in iter_code_lines(folder, exceptions):
        if re.search(pattern, line):
            errors.append(f"[{label}] {path.relative_to(root)}:{number} {line.strip()}")


# Module & layer boundaries
check(engine, r"\b(?:androidx?|com\.modelstudio\.mobile\.(?:runtime|ui|studio|viewmodel))\.", "engine-boundary")
check(app / "studio", r"\bIdeViewModel\b|com\.modelstudio\.mobile\.(?:viewmodel|ui)\.", "studio-boundary")
check(app / "viewmodel", r"\bIdeViewModel\b", "viewmodel-boundary", {"IdeViewModel.kt", "StudioContainer.kt"})

# Safety & hygiene invariants across all production Kotlin sources
for folder in (engine, app):
    check(folder, r"!!", "no-double-bang")
    check(folder, r"\b(?:TODO|FIXME)\b", "no-todo-fixme")
    check(folder, r"\.(?:jsonObject|jsonPrimitive|jsonArray)\b", "use-json-safe", {"JsonSafe.kt"})
    check(folder, r"\.exitValue\s*\(", "use-safe-process-wait")

if errors:
    raise SystemExit("Architecture / invariant check failed\n" + "\n".join(errors))
print("Kotlin boundary and invariant checks passed")
