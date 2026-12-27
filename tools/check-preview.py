"""Drive the actual minified APK on a clean, offline CI emulator."""
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

APP = "io.github.sundaram2021.tapwing.voiceonly"


def shell(*args):
    return subprocess.check_output(["adb", "shell", *map(str, args)], timeout=25).decode().strip()


def find(matches):
    for _ in range(3):
        shell("uiautomator", "dump", "/sdcard/preview.xml")
        window = ET.fromstring(shell("cat", "/sdcard/preview.xml"))
        for node in window.iter("node"):
            if node.get("package") == APP and matches(node):
                return node
        time.sleep(0.5)
    raise AssertionError("Expected preview control missing")


def tap(node):
    left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds")))
    assert right > left and bottom > top and node.get("enabled") == "true"
    shell("input", "tap", (left + right) // 2, (top + bottom) // 2)


if __name__ == "__main__":
    if os.getenv("GITHUB_ACTIONS") != "true" or shell("getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Run only on the disposable Actions emulator")
    find(lambda n: n.get("text") == "Sign in with ChatGPT")
    tap(find(lambda n: n.get("class") == "android.widget.EditText"))
    time.sleep(1)
    shell("input", "text", "help")
    tap(find(lambda n: n.get("content-desc") == "Send command"))
    find(lambda n: "volume 30%" in n.get("text", ""))
    print("optimized_offline_command=PASS")
    tap(find(lambda n: n.get("class") == "android.widget.EditText"))
    time.sleep(1)
    shell("input", "text", "18x7")
    tap(find(lambda n: n.get("content-desc") == "Send command"))
    find(lambda n: "Local answer: 126" in n.get("text", ""))
    print("voice_local_arithmetic=PASS")

    # The target lives in the disposable test APK and accepts no network traffic.
    tap(find(lambda n: n.get("class") == "android.widget.EditText"))
    time.sleep(1)
    shell("input", "text", "open%sTapwing%sTest%sLibrary")
    send = find(lambda n: n.get("content-desc") == "Send command")
    start = time.monotonic()
    tap(send)
    for _ in range(20):
        tasks = shell("dumpsys", "activity", "activities").splitlines()
        pinned = any(APP in line and "mode=pinned" in line for line in tasks)
        target = any("ControlsActivity" in line and "resumedactivity" in line.lower() for line in tasks)
        if pinned and target:
            break
        time.sleep(.4)
    else:
        print("\n".join(line for line in tasks if "tapwing" in line or "mode=pinned" in line))
        raise AssertionError("Expected the real app launch alongside Tapwing Mini")
    print("mini_app_handoff=PASS")
    print("mini_handoff_observed_ms=", round((time.monotonic() - start) * 1000))
