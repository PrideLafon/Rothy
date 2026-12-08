#!/usr/bin/env python3
"""Device tests for Rothy: clone apps, install them, run them, check results.

Runs against whatever `adb` is connected to: the CI emulator or your phone.

    ./gradlew :cloner-core:fatJar :probe:assembleDebug :app:assembleDebug
    python3 scripts/device_test.py [--real-apps] [--summary FILE]

What it checks:
  * the probe app and its clones install side by side;
  * a clone sees the spoofed identity, the original sees the real one;
  * a clone's hard-coded content-provider authority points at the clone;
  * re-cloning installs as an update and keeps the clone's data;
  * a crash in a clone is reported to the Rothy app;
  * (--real-apps) real open-source apps from F-Droid clone and launch
    without crashing.
"""

import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(ROOT, "cloner-core/build/libs/rothy.jar")
PROBE_APK = os.path.join(ROOT, "probe/build/outputs/apk/debug/probe-debug.apk")
ROTHY_APK = os.path.join(ROOT, "app/build/outputs/apk/debug/app-debug.apk")
PROBE = "dev.rothy.probe"
ROTHY = "dev.rothy.app"
ACTIVITY = "dev.rothy.probe.ProbeActivity"

# Open-source apps used as a real-world compatibility baseline.
REAL_APPS = ["de.blinkt.openvpn", "org.schabi.newpipe", "de.danoeh.antennapod"]

SPOOF_ID = "0123456789abcdef"
LAT, LNG = 48.8584, 2.2945

results = []  # (name, passed, detail)


def run(*cmd, check=True, timeout=300):
    """Runs a command and returns its stdout."""
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    if check and p.returncode != 0:
        raise RuntimeError(f"{' '.join(cmd)} failed:\n{p.stdout}\n{p.stderr}")
    return p.stdout


def adb(*args, check=True, timeout=300):
    return run("adb", *args, check=check, timeout=timeout)


def record(name, passed, detail=""):
    results.append((name, passed, detail))
    print(("PASS " if passed else "FAIL ") + name + (f": {detail}" if detail else ""),
          flush=True)


def expect(name, actual, wanted):
    record(name, actual == wanted, f"got {actual!r}, want {wanted!r}")


def clone(apks, out, *opts):
    run("java", "-jar", JAR, "clone", *apks, "-o", out, *opts)


def install(*apks):
    """Installs APKs; returns adb's combined output (errors go to stderr)."""
    cmd = ["adb", "install", "-r", "-t", apks[0]] if len(apks) == 1 \
        else ["adb", "install-multiple", "-r", "-t", *apks]
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
    return (p.stdout + p.stderr).strip()


def probe(pkg, crash=False, attempts=3):
    """Starts the probe activity in `pkg` and returns its JSON report."""
    for _ in range(attempts):
        adb("logcat", "-c")
        nonce = uuid.uuid4().hex
        args = ["shell", "am", "start", "-W", "-S", "-n", f"{pkg}/{ACTIVITY}",
                "--es", "nonce", nonce]
        if crash:
            args += ["--ez", "crash", "true"]
        adb(*args, check=False)
        deadline = time.time() + 20
        while time.time() < deadline:
            for line in adb("logcat", "-d", "-s", "ROTHY_PROBE:I").splitlines():
                if "ROTHY_PROBE" in line and "{" in line:
                    data = json.loads(line[line.index("{"):])
                    if data.get("pkg") == pkg and data.get("nonce") == nonce:
                        return data
            time.sleep(1)
    raise RuntimeError(f"no probe report from {pkg}")


# ---- probe tests --------------------------------------------------------------

def test_probe(work, key):
    out = os.path.join(work, "probe")
    for p in (PROBE, PROBE + ".clone1", PROBE + ".clone2", PROBE + ".clone3"):
        adb("uninstall", p, check=False)

    r = install(PROBE_APK)
    record("original probe installs", "Success" in r, r.strip()[-200:])
    clone([PROBE_APK], out, "-n", "1", "-l", "Probe 1", "--keystore", key,
          "--android-id", SPOOF_ID, "--device", "pixel8",
          "--location", f"{LAT},{LNG}")
    r = install(os.path.join(out, PROBE + ".clone1.apk"))
    record("clone 1 installs next to the original", "Success" in r, r.strip()[-200:])
    clone([PROBE_APK], out, "-n", "2", "--keystore", key, "--random-identity",
          "--language", "fr-FR", "--time-zone", "Asia/Tokyo")
    r = install(os.path.join(out, PROBE + ".clone2.apk"))
    record("clone 2 installs next to both", "Success" in r, r.strip()[-200:])

    clone([PROBE_APK], out, "-n", "3", "--keystore", key, "--safe")
    r = install(os.path.join(out, PROBE + ".clone3.apk"))
    record("safe clone installs next to the others", "Success" in r, r.strip()[-200:])

    orig = probe(PROBE)
    c1 = probe(PROBE + ".clone1")
    c2 = probe(PROBE + ".clone2")
    c3 = probe(PROBE + ".clone3")
    print("original:", orig, "\nclone1:  ", c1, "\nclone2:  ", c2, flush=True)

    record("original sees the real Android ID", orig["androidId"] != SPOOF_ID,
           orig["androidId"])
    expect("original sees its own provider", orig["providerStatic"], PROBE)
    expect("original sees its resource-named provider", orig["providerResource"], PROBE)
    expect("original sees its runtime-named provider", orig["providerRuntime"], PROBE)
    expect("original sees the real location", orig["lat"], 1.5)

    expect("clone 1 Android ID is spoofed", c1["androidId"], SPOOF_ID)
    expect("clone 1 model is spoofed", c1["model"], "Pixel 8")
    expect("clone 1 manufacturer is spoofed", c1["manufacturer"], "Google")
    expect("clone 1 latitude is spoofed", c1["lat"], LAT)
    expect("clone 1 longitude is spoofed", c1["lng"], LNG)
    expect("clone 1 hard-coded provider points at the clone",
           c1["providerStatic"], PROBE + ".clone1")
    expect("clone 1 runtime-built provider points at the clone",
           c1["providerDynamic"], PROBE + ".clone1")
    expect("clone 1 provider name built at runtime points at the clone",
           c1["providerRuntime"], PROBE + ".clone1")
    expect("clone 1 resource-named provider points at the clone",
           c1["providerResource"], PROBE + ".clone1")

    record("clone 2 has a different Android ID from clone 1",
           c2["androidId"] not in (SPOOF_ID, orig["androidId"]), c2["androidId"])
    expect("clone 2 provider points at clone 2", c2["providerStatic"], PROBE + ".clone2")
    def backup_allowed(pkg):
        flags = adb("shell", "dumpsys", "package", pkg, check=False)
        return "ALLOW_BACKUP" in flags
    record("original keeps Android backup", backup_allowed(PROBE))
    record("clone has Android backup off (a re-made clone starts empty)",
           not backup_allowed(PROBE + ".clone1"))

    # Android 13+ applies the per-app language asynchronously on first start,
    # so read it again after a restart.
    c2 = probe(PROBE + ".clone2")
    expect("clone 2 runs in its own time zone", c2["timeZone"], "Asia/Tokyo")
    expect("clone 2 Java locale is French", c2["language"], "fr-FR")
    expect("clone 2 screens use French resources", c2["resLanguage"], "fr-FR")
    record("original keeps the phone's time zone", orig["timeZone"] != "Asia/Tokyo",
           orig["timeZone"])
    # (Android ID can't be compared: since Android 8 it depends on the
    # signing key, so every clone has its own even without spoofing.)
    record("safe clone does not spoof the Android ID", c3["androidId"] != SPOOF_ID,
           c3["androidId"])
    expect("safe clone sees the real model", c3["model"], orig["model"])
    expect("safe clone provider points at the safe clone",
           c3["providerStatic"], PROBE + ".clone3")

    # Re-clone clone 1 (as after an app update) and install over it.
    before = probe(PROBE + ".clone1")["launches"]
    clone([PROBE_APK], out, "-n", "1", "-l", "Probe 1", "--keystore", key)
    r = install(os.path.join(out, PROBE + ".clone1.apk"))
    record("re-clone installs as an update (same key)", "Success" in r, r.strip()[-200:])
    after = probe(PROBE + ".clone1")
    # A retried launch can count twice; what matters is the count wasn't reset.
    record("update keeps the clone's data", after["launches"] > before,
           f"launches {before} -> {after['launches']}")
    expect("update keeps the saved identity", after["androidId"], SPOOF_ID)


def test_crash_report(work, key):
    """A crashing clone sends its report to the Rothy app."""
    if not os.path.isfile(ROTHY_APK):
        record("crash report reaches Rothy", False, "Rothy APK not built")
        return
    adb("uninstall", ROTHY, check=False)
    r = install(ROTHY_APK)
    record("Rothy app installs", "Success" in r, r.strip()[-200:])
    perms = adb("shell", "dumpsys", "package", ROTHY, check=False)
    record("Rothy may open the uninstall screen",
           "android.permission.REQUEST_DELETE_PACKAGES" in perms)
    problem = launch_and_watch(ROTHY, seconds=8)
    record("Rothy opens and lists apps without crashing", problem is None, problem or "")
    adb("shell", "run-as", ROTHY, "rm", "-rf", "files/crashes", check=False)
    pkg = PROBE + ".clone1"
    try:
        probe(pkg, crash=True, attempts=1)
    except RuntimeError:
        pass
    time.sleep(3)
    # Close the "app keeps stopping" dialog so it can't disturb later tests.
    adb("shell", "am", "broadcast", "-a", "android.intent.action.CLOSE_SYSTEM_DIALOGS",
        check=False)
    listing = adb("shell", "run-as", ROTHY, "ls", "files/crashes", check=False)
    files = [f for f in listing.split() if f.endswith(".txt")]
    record("crash report reaches Rothy", any(f.startswith(pkg) for f in files),
           listing.strip()[-200:])
    if files:
        text = adb("shell", "run-as", ROTHY, "cat", f"files/crashes/{files[0]}",
                   check=False)
        record("crash report contains the exception",
               "Rothy probe test crash" in text, text[:200].replace("\n", " | "))


# ---- real apps -------------------------------------------------------------------

def fdroid_apk(pkg, dest):
    """Downloads the suggested F-Droid build of `pkg`."""
    api = f"https://f-droid.org/api/v1/packages/{pkg}"
    try:
        with urllib.request.urlopen(api, timeout=60) as r:
            meta = json.load(r)
    except OSError as e:
        raise RuntimeError(f"{api}: {e}") from e
    codes = [meta.get("suggestedVersionCode")] + [p["versionCode"]
                                                  for p in meta.get("packages", [])]
    for code in [c for c in codes if c]:
        url = f"https://f-droid.org/repo/{pkg}_{code}.apk"
        try:
            with urllib.request.urlopen(url, timeout=300) as r, open(dest, "wb") as f:
                shutil.copyfileobj(r, f)
            return code
        except OSError:
            continue
    raise RuntimeError(f"could not download {pkg} from F-Droid (tried {codes})")


def launch_and_watch(pkg, seconds=15):
    """Launches an app; returns None if it is still alive, else crash text."""
    adb("logcat", "-c")
    adb("shell", "monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1",
        check=False)
    time.sleep(seconds)
    alive = adb("shell", "pidof", pkg, check=False).strip()
    crash = adb("logcat", "-d", "-b", "crash", check=False)
    mine = [l for l in crash.splitlines() if pkg in l]
    if alive and not mine:
        return None
    return "\n".join(crash.splitlines()[:25]) or "process not running"


def test_real_apps(work, key):
    for pkg in REAL_APPS:
        apk = os.path.join(work, pkg + ".apk")
        out = os.path.join(work, "real-" + pkg)
        cpkg = pkg + ".clone1"
        try:
            code = fdroid_apk(pkg, apk)
            adb("uninstall", pkg, check=False)
            adb("uninstall", cpkg, check=False)
            r = install(apk)
            if "Success" not in r:
                record(f"{pkg}: original installs", False, r.strip()[-200:])
                continue
            clone([apk], out, "-n", "1", "--keystore", key, "--random-identity")
            r = install(os.path.join(out, cpkg + ".apk"))
            record(f"{pkg} ({code}): clone installs next to the original",
                   "Success" in r, r.strip()[-200:])
            if "Success" not in r:
                continue
            problem = launch_and_watch(cpkg)
            record(f"{pkg}: clone launches and keeps running", problem is None,
                   (problem or "")[:600])
        except Exception as e:  # noqa: BLE001 - report and continue
            record(f"{pkg}: test ran", False, str(e)[:300])
        finally:
            adb("uninstall", pkg, check=False)
            adb("uninstall", cpkg, check=False)


# ---- main --------------------------------------------------------------------------

def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--real-apps", action="store_true",
                    help="also clone real apps from F-Droid (needs internet)")
    ap.add_argument("--summary", help="append a Markdown report to this file")
    ap.add_argument("--no-crash-test", action="store_true",
                    help="skip the crash-report check")
    args = ap.parse_args()

    for f in (JAR, PROBE_APK):
        if not os.path.isfile(f):
            sys.exit(f"missing {f}; build first (see the top of this script)")
    print(adb("shell", "getprop", "ro.build.version.release").strip(),
          adb("shell", "getprop", "ro.product.model").strip(), flush=True)

    work = tempfile.mkdtemp(prefix="rothy-device-")
    key = os.path.join(work, "test-key.p12")
    try:
        test_probe(work, key)
        if not args.no_crash_test:
            test_crash_report(work, key)
        if args.real_apps:
            test_real_apps(work, key)
    except Exception as e:  # noqa: BLE001
        record("test run finished", False, str(e)[:500])

    failed = [r for r in results if not r[1]]
    if args.summary:
        api = adb("shell", "getprop", "ro.build.version.sdk", check=False).strip()
        with open(args.summary, "a") as s:
            s.write(f"### Device tests on API {api}: "
                    f"{len(results) - len(failed)}/{len(results)} passed\n\n")
            s.write("| | Check | Detail |\n|---|---|---|\n")
            for name, ok, detail in results:
                d = "" if ok else detail.replace("|", "\\|").replace("\n", " ")[:300]
                s.write(f"| {'✅' if ok else '❌'} | {name} | {d} |\n")
            s.write("\n")
    print(f"\n{len(results) - len(failed)}/{len(results)} checks passed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
