"""Read-only Model Studio release check. No application or device state commands."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "Model-Studio-arm64.apk"
PACKAGE = "com.modelstudio.mobile"
CERT = "e9425c2b173caed0976e8feb4518ec8b7627dc5c47e7c318629e1289dc1347ac"
LOCAL, DEVICE, VERSION, SIGN, COLD, LOG = (
    "Yerel APK ve imza", "ADB cihazı", "Kurulu sürüm", "Kurulu APK ve imza",
    "Soğuk açılış", "Açılış logcat")
MANUAL = ("Ekip", "Dosyalar", "Taslaklar", "Kurulum")
SKIP, PASS, FAIL, UNKNOWN = "YAPILMADI", "GEÇTİ", "HATA", "BELİRSİZ"


class Blocked(Exception):
    pass


def tool(name):
    exe = name + ((".bat" if name == "apksigner" else ".exe") if os.name == "nt" else "")
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.getenv(key):
            sdk = Path(os.environ[key])
            dirs = [sdk / "platform-tools"] if name == "adb" else sorted(
                (sdk / "build-tools").glob("*"), reverse=True)
            for folder in dirs:
                if (folder / exe).is_file():
                    return str(folder / exe)
    result = shutil.which(exe)
    if not result:
        raise Blocked(name + " bulunamadı")
    return result


def run(*args):
    # Never print tool output, paths from a device, serials or raw log lines.
    try:
        p = subprocess.run([tool(args[0]), *args[1:]], capture_output=True,
                           timeout=45, encoding="utf-8", errors="replace", stdin=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired):
        raise Blocked("Araç çalışmadı veya süre doldu") from None
    if p.returncode:
        if args[0] == "apksigner" and "DOES NOT VERIFY" in p.stdout + p.stderr:
            raise ValueError("APK imzası geçersiz")
        raise Blocked(args[0] + " komutu tamamlanamadı")
    return p.stdout


def local_release(call=run):
    gradle = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
    version = re.search(r'(?m)^\s*versionName\s*=\s*"([\w.-]+)"', gradle)
    code = re.search(r"(?m)^\s*versionCode\s*=\s*(\d+)", gradle)
    if not (APK.is_file() and version and code):
        raise Blocked("APK veya proje sürümü bulunamadı")
    expected = version[1], code[1]
    with APK.open("rb") as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1048576), b""):
            digest.update(chunk)
    info = call("aapt2", "dump", "badging", str(APK))
    pkg = re.search(r"(?m)^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info)
    if not pkg or (pkg[1], pkg[3], pkg[2]) != (PACKAGE, *expected) or "native-code: 'arm64-v8a'" not in info:
        raise ValueError("Paket, ARM64 veya proje sürümü uyuşmuyor")
    certs = call("apksigner", "verify", "--print-certs", str(APK))
    if re.findall(r"Signer #\d+ certificate SHA-256 digest: ([\da-f]+)", certs.lower(), re.I) != [CERT]:
        raise ValueError("Beklenen imza sertifikası bulunamadı")
    return (*expected, digest.hexdigest())


def select(output, serial):
    rows = [line.split() for line in output.splitlines()
            if line.strip() and not line.startswith(("List of devices", "*"))]
    if serial:
        rows = [row for row in rows if row[0] == serial]
    if not rows:
        raise Blocked("Hedef cihaz bağlı değil")
    if len(rows) != 1:
        raise Blocked("Birden fazla cihaz var. --serial ile hedef seçin")
    if len(rows[0]) < 2 or rows[0][1] != "device":
        raise Blocked("Cihaz çevrimdışı veya ADB izni yok")
    return rows[0][0]


def processes(shell):
    lines = shell("ps", "-A", "-o", "PID,NAME").splitlines()
    if len(lines) < 2 or lines[0].split() != ["PID", "NAME"]:
        raise Blocked("Süreç listesi okunamadı")
    return {row[0] for line in lines[1:] if len(row := line.split()) == 2
            and row[0].isdigit() and row[1] == PACKAGE}


def events(shell, since):
    raw = shell("logcat", "-b", "events", "-d", "-v", "epoch", "-t", "2000",
                "am_proc_start:I", "am_proc_died:I", "am_crash:I", "am_anr:I", "*:S")
    records = []
    for line in raw.splitlines():
        match = re.match(r"^\s*(\d+\.\d+)\s+.*?\b(am_proc_start|am_proc_died|am_crash|am_anr)\s*:\s*"
                         r"\[\d+,(\d+),(?:\d+,)?" + re.escape(PACKAGE) + r"(?:,|\])", line)
        if match and float(match[1]) >= since:
            records.append((match[2], match[3]))
    return records


def observe(shell, seconds, results, sleep, notify):
    if not seconds:
        return
    if processes(shell):
        results[COLD] = SKIP, "Süreç zaten çalışıyor. Zorla durdurulmadı"
        return
    now = shell("date", "+%s").strip()
    if not re.fullmatch(r"\d{9,12}", now):
        raise Blocked("Cihaz saati okunamadı")
    # Exclude all events from the second before the operator is prompted.
    sleep(1.1)
    if processes(shell):
        raise Blocked("Gözlem öncesinde süreç başladı")
    notify(f"Şimdi tablette Model Studio’yu elle açın ve {seconds} saniye ön planda bırakın.")
    sleep(seconds)
    records = events(shell, int(now) + 1)
    starts = [pid for tag, pid in records if tag == "am_proc_start"]
    if any(tag in ("am_crash", "am_anr", "am_proc_died") for tag, _ in records):
        results[LOG] = FAIL, "Pakete ait çökme, ANR veya süreç sonlanması"
        results[COLD] = FAIL, "Süreç kararlı kalmadı"
        return
    if len(starts) != 1:
        results[LOG] = UNKNOWN, "Tek bir yeni süreç başlangıcı doğrulanamadı"
        results[COLD] = UNKNOWN, "Açılış kanıtı eksik"
        return
    results[LOG] = PASS, f"{seconds} sn içinde ilgili çökme veya ANR kaydı görülmedi"
    foreground = shell("dumpsys", "activity", "activities")
    active = re.search(r"(?m)^.*(?:mResumedActivity|topResumedActivity|ResumedActivity):?\s*[=:]?\s*"
                       r"ActivityRecord\{[^\n]*\s" + re.escape(PACKAGE) +
                       r"/(?:com\.(?:antigravity|modelstudio)\.mobile\.)?\.?MainActivity(?:\s|\})", foreground)
    if processes(shell) != {starts[0]}:
        results[COLD] = FAIL, "Başlayan süreç gözlem sonunda aynı değil"
    elif active:
        results[COLD] = PASS, "Yeni süreç ve ön plandaki MainActivity doğrulandı"
    else:
        results[COLD] = UNKNOWN, "MainActivity ön planda doğrulanamadı"


def verify(serial=None, seconds=0, call=run, local=local_release, sleep=time.sleep, notify=print):
    results = {key: (SKIP, "") for key in (LOCAL, DEVICE, VERSION, SIGN, COLD, LOG, *MANUAL)}
    step = LOCAL
    try:
        version, code, digest = local()
        results[step] = PASS, f"{version} ({code}) ARM64 SHA-256 {digest}"
        step = DEVICE
        target = select(call("adb", "devices"), serial)

        def shell(*args):
            return call("adb", "-s", target, "shell", *args)

        sdk = shell("getprop", "ro.build.version.sdk").strip()
        abi = shell("getprop", "ro.product.cpu.abilist").strip()
        if not sdk.isdigit() or not abi:
            raise Blocked("Android sürümü veya ABI okunamadı")
        if int(sdk) < 26 or "arm64-v8a" not in abi.split(","):
            raise ValueError("Android API veya ARM64 uyumsuz")
        results[step] = PASS, f"API {int(sdk)}, arm64-v8a"
        step = VERSION
        user = shell("am", "get-current-user").strip()
        if not re.fullmatch(r"[0-9]+", user):
            raise Blocked("Etkin Android kullanıcısı belirlenemedi")
        paths = shell("pm", "path", "--user", user, PACKAGE).splitlines()
        if len(paths) != 1 or not re.fullmatch(r"package:/data/app/[A-Za-z0-9._~+=/-]+/base\.apk", paths[0]):
            raise Blocked("Tek kurulu base.apk doğrulanamadı")
        path = paths[0][8:]
        if ".." in path.split("/"):
            raise Blocked("Geçersiz paket yolu")
        info = shell("dumpsys", "package", PACKAGE)
        v = re.search(r"\bversionName=([^\s]+)", info)
        c = re.search(r"\bversionCode=(\d+)\b", info)
        if not v or not c:
            raise Blocked("Kurulu sürüm okunamadı")
        if (v[1], c[1]) != (version, code):
            raise ValueError("Kurulu sürüm proje sürümüyle uyuşmuyor")
        results[step] = PASS, f"{version} ({code})"
        step = SIGN
        sha = shell("sha256sum", path).split()
        if len(sha) != 2 or sha[1] != path or not re.fullmatch("[0-9a-f]{64}", sha[0]):
            raise Blocked("Kurulu APK özeti okunamadı")
        if sha[0] != digest:
            raise ValueError("APK baytları farklı. Kurulu imza doğrulanamadı")
        results[step] = PASS, "İmzalı yerel APK ile birebir aynı"
        step = COLD
        observe(shell, seconds, results, sleep, notify)
    except (Blocked, OSError) as error:
        results[step] = UNKNOWN, str(error) if isinstance(error, Blocked) else "Dosya okunamadı"
    except ValueError as error:
        results[step] = FAIL, str(error)
    return results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="adb devices listesindeki hedef")
    parser.add_argument("--observe", type=int, default=0, metavar="SECONDS", help="Elle açılışı 10–120 sn gözle")
    args = parser.parse_args()
    if args.observe and not 10 <= args.observe <= 120:
        parser.error("--observe 10–120 saniye olmalı")
    results = verify(args.serial, args.observe, notify=lambda msg: print(msg, flush=True))
    for key, (status, detail) in results.items():
        print(f"[{status}] {key}  {detail}".rstrip())
    print("Elle testler için docs/ADB-VERIFY.md")
    required = (LOCAL, DEVICE, VERSION, SIGN, COLD, LOG) if args.observe else (LOCAL, DEVICE, VERSION, SIGN)
    if any(results[k][0] == FAIL for k in required):
        return 1
    return 0 if all(results[k][0] == PASS for k in required) else 2


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
