#!/usr/bin/env python3
"""Drive the real Lab service without Instrumentation replacing its host process.

Only an emulator, the fixed Lab package and the counter-only native probe are allowed.
Authorization must already be granted through visible system UI. No secure-setting
writes, permission grants, root, Shizuku, install or uninstall commands are performed.
"""
import argparse
import json
import pathlib
import re
import subprocess
import tempfile
import time

HOST = "com.kongye.sandbox.lab"
PROBE = "com.kongye.sandboxprobe"
RECEIVER = f"{HOST}/io.virtualapp.clicker.ClickerQaReceiver"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default="emulator-5580")
    parser.add_argument("--output", default="build/qa/clicker-real-overlay-evidence")
    parser.add_argument("--backend", choices=("accessibility", "shizuku"), default="accessibility")
    parser.add_argument("--keyboard", action="store_true", help="Exercise the target's real keyboard while controls remain interactive")
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        raise SystemExit("Refusing to drive a non-emulator device")
    output = pathlib.Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    assertions = 0

    def check(ok, message):
        nonlocal assertions
        assertions += 1
        if not ok:
            raise AssertionError(message)

    def adb(*values, binary=False):
        result = subprocess.run([args.adb, "-s", args.serial, *map(str, values)],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                timeout=40, check=True)
        return result.stdout if binary else result.stdout.decode("utf-8", errors="replace")

    def command(op):
        text = adb("shell", "am", "broadcast", "--receiver-foreground", "-n", RECEIVER, "--es", "op", op)
        match = re.search(r'Broadcast completed: result=(\d+), data="(.*)"', text)
        if not match or match.group(1) != "0":
            raise AssertionError(f"Lab bridge rejected {op}: {text}")
        return json.loads(match.group(2))

    def wait(predicate, message, timeout=20):
        end = time.monotonic() + timeout
        last = None
        while time.monotonic() < end:
            last = command("state")
            if predicate(last):
                check(True, message)
                return last
            time.sleep(0.4)
        raise AssertionError(f"{message}; last state: {last}")

    def wait_focus(component):
        end = time.monotonic() + 10
        while time.monotonic() < end:
            windows = adb("shell", "dumpsys", "window")
            if any("mCurrentFocus=" in line and component in line for line in windows.splitlines()):
                # A broadcast/startActivity returning does not mean the next page was drawn.
                time.sleep(0.35)
                check(True, f"Window focus reached {component}")
                return
            time.sleep(0.25)
        raise AssertionError(f"Window never focused {component}")

    def shot(name):
        (output / name).write_bytes(adb("exec-out", "screencap", "-p", binary=True))

    def point(bounds):
        return (bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2

    def tap(x, y):
        adb("shell", "input", "tap", round(x), round(y))

    def counter():
        with tempfile.TemporaryDirectory(prefix="clicker-counter-") as tmp:
            local = pathlib.Path(tmp) / "state.json"
            adb("pull", f"/sdcard/Android/data/{PROBE}/files/clicker_counter/state.json", local)
            if local.stat().st_size > 4096:
                raise AssertionError("Counter fixture returned oversized data")
            return json.loads(local.read_text())

    def count_is(value):
        try:
            return counter()["count"] == value
        except (subprocess.CalledProcessError, FileNotFoundError):
            return False

    command("use-" + args.backend)
    state = command("state")
    check(state.get("granted"), f"Manually authorize the selected {args.backend} backend through system UI first")
    check(state.get("serviceLabel") == "空叶定位（测试） · 连点器", "Installed service label did not identify the Lab variant")
    density_text = adb("shell", "wm", "density")
    densities = re.findall(r"(?:Physical|Override) density: (\d+)", density_text)
    density = int(densities[-1]) / 160.0
    size_text = adb("shell", "wm", "size")
    sizes = re.findall(r"(?:Physical|Override) size: (\d+)x(\d+)", size_text)
    width, height = map(int, sizes[-1])

    def controls_ready(s):
        bounds = s.get("bounds")
        return s.get("expanded") and not s.get("transitioning") and bounds and len(bounds) == 4 \
            and bounds[2] - bounds[0] >= 144 * density and bounds[3] - bounds[1] >= 200 * density \
            and all(s.get(key) and len(s[key]) == 4 for key in ("startBounds", "foldBounds", "closeBounds"))

    def wait_controls(message, predicate=lambda s: True):
        previous = None

        def settled(s):
            nonlocal previous
            if not controls_ready(s) or not predicate(s):
                previous = None
                return False
            bounds = tuple(tuple(s[key]) for key in ("bounds", "startBounds", "foldBounds", "closeBounds"))
            stable = bounds == previous
            previous = bounds
            return stable

        return wait(settled, message)

    try:
        command("enable")
        if args.backend == "accessibility":
            state = wait(lambda s: s.get("connected"), "System-authorized service did not connect")
            pid = state["pid"]
        command("launch")
        wait_focus(f"{PROBE}/")
        check(counter()["count"] == 0, "Initial counter was not reset for this launch")
        check(command("acquire").get("token", 0) > 0, "Explicit already-foreground launch was not accepted")
        if args.backend == "shizuku":
            state = wait(lambda s: s.get("connected"), "Explicit Shizuku runtime did not connect")
            pid = state["pid"]
        state = wait(lambda s: s.get("visible") and not s.get("expanded"),
                     "Already-foreground target never received the default bubble")
        check(abs(state["bounds"][2] - state["bounds"][0] - 48 * density) <= 2,
              "Default entry did not retain the full touch window")
        check(state["pid"] == pid, "Displaying controls restarted the host process")
        shot("bubble-default.png")
        tap(*point(state["bounds"]))
        wait_controls("Tapping the bubble did not lay out stable controls")
        command("prepare")
        state = wait_controls("Safe counter point did not become startable", lambda s: s.get("startEnabled"))
        shot("controls-expanded.png")
        tap(*point(state["startBounds"]))
        end = time.monotonic() + 10
        while time.monotonic() < end and not count_is(3):
            time.sleep(0.3)
        check(count_is(3), f"Three real {args.backend} inputs did not reach the counter")
        native_pid = counter()["pid"]
        time.sleep(0.4)
        check(counter()["count"] == 3, "Finite run continued clicking")
        state = command("state")
        tap(*point(state["closeBounds"]))
        wait(lambda s: not s.get("visible"), "Visible Close button did not end this session")
        for i in range(6):
            check(command("acquire").get("token", 0) > 0, "Fresh launch after Close was rejected")
            state = wait(lambda s: s.get("visible") and not s.get("expanded"),
                         "Close required a settings toggle, reinstall or restart")
            check(state["pid"] == pid and state.get("granted"), "Reopen restarted the host or lost authorization")
            sample = counter()
            check(sample["pid"] == native_pid and sample["count"] == 3,
                  "Reopen restarted the target or automatically clicked")
            if i < 5:
                command("close")
        x, y = point(state["bounds"])
        close_x, close_y = width / 2, height - 92 * density
        process = subprocess.Popen([args.adb, "-s", args.serial, "shell", "input", "draganddrop",
                                    str(round(x)), str(round(y)), str(round(close_x)), str(round(close_y)), "900"],
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            time.sleep(0.65)
            shot("drag-close-target.png")
            out, error = process.communicate(timeout=10)
            check(process.returncode == 0, f"Real long-press drag failed: {error.decode(errors='replace')}")
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
        wait(lambda s: not s.get("visible"), "Dragging to the bottom target did not close controls")
        check(command("acquire").get("token", 0) > 0, "Drag-close blocked a fresh launch")
        state = wait(lambda s: s.get("visible") and not s.get("expanded"), "Drag-close became permanent")
        x, y = point(state["bounds"])
        adb("shell", "input", "draganddrop", round(x), round(y), round(16 * density), round(y + 64 * density), 650)
        state = wait(lambda s: s.get("visible") and s.get("bounds", [999])[0] <= 1
                     and abs(s["bounds"][2] - s["bounds"][0] - 48 * density) <= 2,
                     "Released bubble did not dock half hidden at the left edge")
        shot("bubble-left.png")
        tap(*point(state["bounds"]))
        state = wait_controls("Left-edge controls did not settle and become interactive", lambda s: s.get("startEnabled"))
        full_panel_bounds = state["bounds"]
        (output / "fold-before-state.json").write_text(json.dumps(state, ensure_ascii=False, indent=2))
        shot("left-controls-before-fold.png")
        tap(*point(state["foldBounds"]))
        wait(lambda s: s.get("visible") and not s.get("expanded") and s.get("bounds")
             and abs(s["bounds"][2] - s["bounds"][0] - 48 * density) <= 2,
             "Manual Fold did not lay out the full-touch entry")
        check(counter()["count"] == 3 and counter()["pid"] == native_pid, "Manual fold restarted the target or resumed clicks")
        if args.keyboard:
            tap(width / 2, 278 * density)
            end = time.monotonic() + 10
            while time.monotonic() < end:
                if re.search(r"mInputShown=true", adb("shell", "dumpsys", "input_method")):
                    break
                time.sleep(0.2)
            else:
                raise AssertionError("The real target keyboard did not appear")
            state = wait(lambda s: s.get("visible") and not s.get("expanded") and s.get("keyboardVisible")
                         and s.get("safe") and s.get("bounds") and s["bounds"][3] <= s["safe"][3] + 1,
                         "Keyboard appearance did not retain and reposition the entry")
            created = state["createdWindows"]
            for _ in range(12):
                time.sleep(0.3)
                sample = command("state")
                check(sample.get("visible") and sample.get("keyboardVisible") and sample["createdWindows"] == created,
                      "Entry flickered/recreated while keyboard was shown")
                state = sample  # Shizuku metadata/layout is asynchronous; do not tap a pre-IME coordinate.
            (output / "keyboard-entry-state.json").write_text(json.dumps(state, ensure_ascii=False, indent=2))
            shot("keyboard-entry.png")
            tap(*point(state["bounds"]))
            state = wait_controls("Keyboard prevented opening stable, safely paused controls",
                                  lambda s: s.get("keyboardVisible") and not s.get("startEnabled")
                                  and "键盘" in s.get("status", ""))
            check(state["bounds"][3] <= state["safe"][3] + 1, "Controls remained underneath the wide bottom keyboard")
            (output / "keyboard-state.json").write_text(json.dumps(state, ensure_ascii=False, indent=2))
            (output / "keyboard-windows.txt").write_text(adb("shell", "dumpsys", "window", "-a"))
            shot("keyboard-controls.png")
            created = state["createdWindows"]
            for _ in range(12):
                time.sleep(0.3)
                sample = command("state")
                check(sample.get("visible") and sample.get("expanded") and not sample.get("startEnabled")
                      and sample["createdWindows"] == created, "Expanded keyboard controls flickered or enabled input")
            adb("shell", "input", "keyevent", 4)
            end = time.monotonic() + 10
            while time.monotonic() < end:
                if not re.search(r"mInputShown=true", adb("shell", "dumpsys", "input_method")):
                    break
                time.sleep(0.2)
            else:
                raise AssertionError("The real keyboard did not hide")
            for _ in range(12):
                time.sleep(0.3)
                sample = command("state")
                check(sample.get("visible") and sample["createdWindows"] == created, "Controls flickered/recreated after keyboard hiding")
            state = wait_controls("Keyboard hiding did not restore a safe, manually startable panel",
                                  lambda s: not s.get("keyboardVisible") and s.get("startEnabled"))
            check(all(abs(a - b) <= 2 for a, b in zip(state["bounds"], full_panel_bounds)),
                  "Keyboard clamping permanently changed the user's control position")
            (output / "keyboard-hidden-state.json").write_text(json.dumps(state, ensure_ascii=False, indent=2))
            shot("keyboard-hidden-controls.png")
            check(counter()["count"] == 3 and counter()["pid"] == native_pid, "Keyboard transitions resumed clicks or restarted the target")
        command("settings")
        wait(lambda s: not s.get("visible") and s.get("granted"), "Controls did not hide on host Settings")
        wait_focus(f"{HOST}/io.virtualapp.clicker.ClickerSettingsActivity")
        shot("settings-help.png")
        command("accessibility")
        wait_focus("com.android.settings/")
        check(command("state").get("granted"), "Opening system Settings repeated/lost authorization")
        shot("accessibility-route.png")
        command("return")
        wait_focus(f"{PROBE}/")
        check(counter()["count"] == 3 and counter()["pid"] == native_pid,
              "Leaving the target continued clicks or restarted it")
        print(f"PASS real ClickerOverlay: {assertions} assertions; host/target PIDs preserved; no repeated grant")
    except Exception:
        shot("failure.png")
        (output / "failure-state.json").write_text(json.dumps(command("state"), ensure_ascii=False, indent=2))
        raise
    finally:
        command("disable")


if __name__ == "__main__":
    main()
