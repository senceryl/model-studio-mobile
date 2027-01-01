"""Synthetic ADB transcripts only. Never invokes a device or SDK tool."""
import unittest
import verify_adb as kit

PKG = kit.PACKAGE
BASE = "/data/app/~~Q+Q==/com.modelstudio.mobile-Ab==/base.apk"
SHA = "b" * 64
PS = "PID NAME\n1 init\n"
START = f"1700000002.101  121  189 I am_proc_start: [0,420,10123,{PKG},activity,MainActivity]\n"


class Fake:
    def __init__(self):
        self.devices = "List of devices attached\nprivate-id\tdevice\n"
        self.results = {
            "getprop ro.build.version.sdk": "30",
            "getprop ro.product.cpu.abilist": "arm64-v8a,armeabi-v7a",
            "am get-current-user": "0",
            "pm path --user 0 " + PKG: "package:" + BASE,
            "dumpsys package " + PKG: "versionName=7.0.0-dev.4\n versionCode=54 minSdk=26",
            "sha256sum " + BASE: SHA + "  " + BASE,
            "date +%s": "1700000000",
            "logcat -b events -d -v epoch -t 2000 am_proc_start:I am_proc_died:I am_crash:I am_anr:I *:S": START,
            "dumpsys activity activities": "mResumedActivity: ActivityRecord{c33 u0 " +
                PKG + "/com.modelstudio.mobile.MainActivity t8}",
        }
        self.states = [PS, PS, PS + "420 " + PKG]
        self.trace = []

    def __call__(self, *cmd):
        self.trace.append(cmd)
        if cmd == ("adb", "devices"):
            return self.devices
        if cmd[:4] != ("adb", "-s", "private-id", "shell"):
            raise AssertionError("Unexpected command")
        key = " ".join(cmd[4:])
        if key == "ps -A -o PID,NAME":
            return self.states.pop(0)
        if key not in self.results:
            raise AssertionError("Unexpected shell action")
        return self.results[key]

    def check(self, serial=None, seconds=15):
        return kit.verify(serial, seconds, self, lambda: ("7.0.0-dev.4", "54", SHA),
                          lambda _: None, lambda _: None)

    def logs(self, lines):
        self.results[next(k for k in self.results if k.startswith("logcat"))] = lines


class SyntheticAdbTests(unittest.TestCase):
    def test_cold_success_manual_pending_no_raw_log_or_serial(self):
        fake = Fake()
        fake.logs(START + "unrelated private payload")
        report = fake.check()
        for key in (kit.LOCAL, kit.DEVICE, kit.VERSION, kit.SIGN, kit.COLD, kit.LOG):
            self.assertEqual(report[key][0], kit.PASS)
        self.assertTrue(all(report[key][0] == kit.SKIP for key in kit.MANUAL))
        self.assertNotIn("private", str(report))

    def test_default_no_observation(self):
        fake = Fake()
        report = fake.check(seconds=0)
        self.assertEqual(report[kit.COLD][0], kit.SKIP)
        self.assertEqual(len(fake.states), 3)

    def test_missing_unauthorized_offline_multiple_wrong_target(self):
        for rows in ("", "a unauthorized", "a offline", "a device\nb device"):
            fake = Fake()
            fake.devices = rows
            self.assertEqual(fake.check()[kit.DEVICE][0], kit.UNKNOWN)
            self.assertEqual(fake.trace, [("adb","devices")])
        self.assertEqual(Fake().check("other")[kit.DEVICE][0], kit.UNKNOWN)

    def test_selected_device_only(self):
        fake = Fake()
        fake.devices += "another device\n"
        self.assertEqual(fake.check("private-id")[kit.SIGN][0], kit.PASS)

    def test_mismatch_stops_before_observation(self):
        for key, value, step in (("sha256sum " + BASE, "a"*64 + "  " + BASE, kit.SIGN),
                                 ("dumpsys package " + PKG, "versionCode=52 versionName=6.7.7", kit.VERSION),
                                 ("getprop ro.product.cpu.abilist", "x86", kit.DEVICE)):
            fake = Fake()
            fake.results[key] = value
            report = fake.check()
            self.assertEqual(report[step][0], kit.FAIL)
            self.assertEqual(report[kit.COLD][0], kit.SKIP)

    def test_path_from_device_cannot_add_shell_commands(self):
        for suffix in (";echo unsafe", "\npackage:/data/app/split.apk", "/../base.apk"):
            fake = Fake()
            fake.results["pm path --user 0 " + PKG] += suffix
            self.assertEqual(fake.check()[kit.VERSION][0], kit.UNKNOWN)

    def test_warm_process_is_never_stopped(self):
        fake = Fake()
        fake.states[0] += "420 " + PKG
        self.assertEqual(fake.check()[kit.COLD][0], kit.SKIP)
        self.assertEqual(len(fake.states), 2)

    def test_missing_or_duplicate_launch_evidence(self):
        for lines in ("", START * 2, START.replace("1700000002","1699999999")):
            fake = Fake()
            fake.logs(lines)
            self.assertEqual(fake.check()[kit.LOG][0], kit.UNKNOWN)

    def test_crash_anr_or_exit_fails_even_when_app_restarts(self):
        for tag in ("am_crash", "am_anr", "am_proc_died"):
            fake = Fake()
            fake.logs(START + f"1700000004.222 100 105 I {tag}: [0,420,{PKG},private]\n")
            self.assertEqual(fake.check()[kit.LOG][0], kit.FAIL)

    def test_old_and_unrelated_crashes_excluded(self):
        fake = Fake()
        crash = START.replace("am_proc_start", "am_crash")
        fake.logs(crash.replace("1700000002","1699999999") + START + crash.replace(PKG,PKG+".other"))
        self.assertEqual(fake.check()[kit.LOG][0], kit.PASS)

    def test_lost_process_and_background(self):
        fake = Fake()
        fake.states[-1] = PS
        self.assertEqual(fake.check()[kit.COLD][0], kit.FAIL)
        fake = Fake()
        fake.results["dumpsys activity activities"] = "another activity"
        self.assertEqual(fake.check()[kit.COLD][0], kit.UNKNOWN)


if __name__ == "__main__":
    unittest.main()
