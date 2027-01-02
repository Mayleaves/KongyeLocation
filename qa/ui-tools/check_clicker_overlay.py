#!/usr/bin/env python3
"""Drive the real Lab service without Instrumentation replacing its host process.

Only an emulator, the fixed Lab package and the fixed counter-only native probe are allowed.
Authorization must already be granted through visible system UI. No secure-setting writes,
permission grants, root, install or uninstall commands are performed.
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
ALLOWED_OPS = {"use-accessibility", "use-shizuku", "enable", "disable", "close", "launch",
               "return", "settings", "accessibility", "acquire", "prepare", "prepare-two", "state"}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default="emulator-5580")
    parser.add_argument("--output", default="build/qa/clicker-compact-overlay-evidence")
    parser.add_argument("--backend", choices=("accessibility", "shizuku"), default="accessibility")
    parser.add_argument("--keyboard", action="store_true", help="Exercise the target's real keyboard")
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

    def adb(*values, binary=False, timeout=40):
        result = subprocess.run([args.adb, "-s", args.serial, *map(str, values)],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                timeout=timeout, check=True)
        return result.stdout if binary else result.stdout.decode("utf-8", errors="replace")

    def command(op):
        if op not in ALLOWED_OPS:
            raise AssertionError(f"Unsupported fixed QA operation: {op}")
        text = adb("shell", "am", "broadcast", "--receiver-foreground", "-n", RECEIVER, "--es", "op", op)
        match = re.search(r'Broadcast completed: result=(\d+), data="(.*)"', text)
        if not match or match.group(1) != "0":
            raise AssertionError(f"Lab bridge rejected {op}: {text}")
        return json.loads(match.group(2))

    def wait(predicate, message, timeout=22, interval=0.25):
        end = time.monotonic() + timeout
        last = None
        while time.monotonic() < end:
            last = command("state")
            if predicate(last):
                check(True, message)
                return last
            time.sleep(interval)
        raise AssertionError(f"{message}; last state: {last}")

    def wait_focus(component):
        end = time.monotonic() + 10
        while time.monotonic() < end:
            windows = adb("shell", "dumpsys", "window")
            if any("mCurrentFocus=" in line and component in line for line in windows.splitlines()):
                time.sleep(0.35)
                check(True, f"Window focus reached {component}")
                return
            time.sleep(0.25)
        raise AssertionError(f"Window never focused {component}")

    def shot(name):
        (output / name).write_bytes(adb("exec-out", "screencap", "-p", binary=True))

    def save_state(name, state):
        (output / name).write_text(json.dumps(state, ensure_ascii=False, indent=2))

    def point(bounds):
        return (bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2

    def tap(x, y):
        adb("shell", "input", "tap", round(x), round(y))

    def counter():
        with tempfile.TemporaryDirectory(prefix="clicker-counter-") as tmp:
            local = pathlib.Path(tmp) / "state.json"
            adb("pull", f"/sdcard/Android/data/{PROBE}/files/clicker_counter/state.json", local)
            check(local.stat().st_size <= 4096, "Counter fixture returned oversized data")
            return json.loads(local.read_text())

    def count_is(value):
        try:
            return counter()["count"] == value
        except (subprocess.CalledProcessError, FileNotFoundError, json.JSONDecodeError):
            return False

    def marker_animating(s):
        if s.get("markerAnimating") or s.get("markerWindowTransitions", 0) > 0:
            return True
        for item in s.get("markerStates") or []:
            if item.get("animating"):
                return True
            if 0.001 < item.get("appear", 1) < 0.999 or item.get("exit", 0) > 0.001:
                return True
            if 0.001 < item.get("selection", 0) < 0.999:
                return True
        return False

    def marker_at(state, expected, message):
        centers = []
        for bounds in state.get("markers") or []:
            if not bounds or len(bounds) != 4:
                return False
            centers.append(((bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2))
        check(len(centers) == len(expected), f"{message}: marker count {centers} vs {expected}")
        for i, ((mx, my), (ex, ey)) in enumerate(zip(centers, expected)):
            check(abs(mx - ex) <= 2 and abs(my - ey) <= 2, f"{message}: marker {i + 1} at {mx},{my} != {ex},{ey}")
        return True

    def controls_ready(s):
        bounds = s.get("bounds")
        return (s.get("expanded") and not s.get("transitioning") and bounds and len(bounds) == 4
                and 52 * density <= bounds[2] - bounds[0] <= 64 * density
                and bounds[3] - bounds[1] >= 250 * density
                and all(s.get(key) and len(s[key]) == 4 for key in
                        ("startBounds", "foldBounds", "closeBounds", "addBounds", "removeBounds", "settingsBounds")))

    def controls_settled(s, markers_expected=1, predicate=lambda s: True):
        if not controls_ready(s) or marker_animating(s) or not predicate(s):
            return False
        markers = s.get("markers") or []
        return len(markers) == markers_expected and all(m and len(m) == 4 for m in markers)

    def wait_controls(message, predicate=lambda s: True, timeout=22):
        previous = None

        def settled(s):
            nonlocal previous
            if not controls_settled(s, 1, predicate):
                previous = None
                return False
            bounds = tuple(tuple(s[key]) for key in ("bounds", "startBounds", "foldBounds", "closeBounds"))
            markers = tuple(tuple(m) for m in s.get("markers") or [])
            stable = previous is not None and bounds == previous[0] and markers == previous[1]
            previous = (bounds, markers)
            return stable

        return wait(settled, message, timeout=timeout)

    try:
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
        top = round(24 * density)
        expected_point = [(64 * density, top + 164 * density)]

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
                     "Already-foreground target never received the default capsule entry")
        check(abs(state["bounds"][2] - state["bounds"][0] - 48 * density) <= 2
              and abs(state["bounds"][3] - state["bounds"][1] - 48 * density) <= 2,
              "Default entry did not retain the full touch window")
        check(state["pid"] == pid, "Displaying controls restarted the host process")
        shot("bubble-default.png")
        command("prepare")
        state = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning")
                     and len(s.get("markers") or []) == 1 and not marker_animating(s),
                     "Collapsed entry did not show the prepared persistent marker")
        check(marker_at(state, expected_point, "Single persistent marker"), "Single marker missing")
        tap(*point(state["bounds"]))
        state = wait_controls("Tapping the bubble did not lay out stable startable compact controls",
                              lambda s: s.get("startEnabled"))
        check(marker_at(state, expected_point, "Single persistent marker"), "Single marker missing")
        check(counter()["count"] == 0 and counter()["pid"] >= 0, "Preparing points clicked the target")
        save_state("controls-expanded-state.json", state)
        shot("controls-expanded.png")

        # Dragging the narrow bar must reposition it, not collapse/hide it.
        panel_before = state["bounds"]
        handle_x = (panel_before[0] + panel_before[2]) / 2
        handle_y = panel_before[1] + 14 * density
        drag_direction = -1 if handle_x > width / 2 else 1
        adb("shell", "input", "swipe", round(handle_x), round(handle_y),
            round(handle_x + drag_direction * 100 * density), round(handle_y), 650)
        dragged = wait_controls("Dragging the narrow bar did not keep stable expanded controls",
                                lambda s: s.get("startEnabled") and abs(s["bounds"][0] - panel_before[0]) >= 20 * density)
        check(dragged.get("expanded"), "Dragging the narrow bar auto-collapsed it")
        check(marker_at(dragged, expected_point, "Marker after narrow-bar drag"), "Marker missing after drag")
        check(counter()["count"] == 0, "Dragging the narrow bar clicked the target")
        save_state("panel-dragged-state.json", dragged)
        shot("panel-dragged.png")
        full_panel_bounds = dragged["bounds"]
        tap(*point(dragged["startBounds"]))
        end = time.monotonic() + 10
        while time.monotonic() < end and not count_is(3):
            time.sleep(0.3)
        check(count_is(3), f"Three real {args.backend} inputs did not reach the counter")
        native_pid = counter()["pid"]
        time.sleep(0.4)
        check(counter()["count"] == 3, "Finite run continued clicking")
        state = command("state")
        check(isinstance(state.get("panelViews"), list)
              and not any(v.get("text", "").strip() for v in state["panelViews"]),
              "Icon toolbar displayed a click count or other text")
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
                                    str(round(x)), str(round(y)), str(round(close_x)), str(round(close_y)), "1000"],
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            time.sleep(0.75)
            shot("drag-close-target.png")
            out, error = process.communicate(timeout=12)
            check(process.returncode == 0, f"Real long-press drag failed: {error.decode(errors='replace')}")
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
        wait(lambda s: not s.get("visible"), "Dragging to the bottom target did not close controls")
        check(command("acquire").get("token", 0) > 0, "Drag-close blocked a fresh launch")
        state = wait(lambda s: s.get("visible") and not s.get("expanded"), "Drag-close became permanent")
        x, y = point(state["bounds"])
        adb("shell", "input", "draganddrop", round(x), round(y),
            round(16 * density), round(y + 64 * density), 700)
        state = wait(lambda s: s.get("visible") and s.get("bounds", [999])[0] <= 1
                     and abs(s["bounds"][2] - s["bounds"][0] - 48 * density) <= 2,
                     "Released bubble did not dock half hidden at the left edge")
        shot("bubble-left.png")
        command("prepare")
        state = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning") and len(s.get("markers") or []) == 1
                     and not marker_animating(s), "Left-docked entry lost the persistent marker")
        check(marker_at(state, expected_point, "Marker with folded left entry"), "Fold marker missing")
        tap(*point(state["bounds"]))
        state = wait_controls("Left-edge controls did not settle and become interactive", lambda s: s.get("startEnabled"))
        full_panel_bounds = state["bounds"]
        (output / "fold-before-state.json").write_text(json.dumps(state, ensure_ascii=False, indent=2))
        shot("left-controls-before-fold.png")
        tap(*point(state["foldBounds"]))
        folded = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning") and s.get("bounds")
                      and abs(s["bounds"][2] - s["bounds"][0] - 48 * density) <= 2
                      and len(s.get("markers") or []) == 1 and not marker_animating(s),
                      "Manual Fold did not lay out the full-touch entry with persistent markers")
        marker_at(folded, expected_point, "Marker while folded")
        check(counter()["count"] == 3 and counter()["pid"] == native_pid,
              "Manual fold restarted the target or resumed clicks")
        shot("folded-with-marker.png")
        if args.keyboard:
            tap(width / 2, top + 254 * density)
            end = time.monotonic() + 10
            while time.monotonic() < end:
                if re.search(r"mInputShown=true", adb("shell", "dumpsys", "input_method")):
                    break
                time.sleep(0.2)
            else:
                raise AssertionError("The real target keyboard did not appear")
            state = wait(lambda s: s.get("visible") and not s.get("expanded") and s.get("keyboardVisible")
                         and s.get("safe") and s.get("bounds") and s["bounds"][3] <= s["safe"][3] + 1
                         and len(s.get("markers") or []) == 1,
                         "Keyboard appearance did not keep and reposition the entry and marker")
            created = state["createdWindows"]
            for _ in range(10):
                time.sleep(0.3)
                sample = command("state")
                check(sample.get("visible") and sample.get("keyboardVisible")
                      and sample["createdWindows"] == created,
                      "Entry/marker flickered or recreated while keyboard was shown")
                state = sample
            save_state("keyboard-entry-state.json", state)
            shot("keyboard-entry.png")
            tap(*point(state["bounds"]))
            state = wait_controls("Keyboard prevented opening stable, safely paused compact controls",
                                  lambda s: s.get("keyboardVisible") and not s.get("startEnabled")
                                  and "键盘" in s.get("status", ""))
            check(state["bounds"][3] <= state["safe"][3] + 1,
                  "Compact controls remained underneath the wide bottom keyboard")
            check(state["bounds"][2] - state["bounds"][0] <= 64 * density,
                  "Compact controls widened while keyboard was shown")
            save_state("keyboard-state.json", state)
            (output / "keyboard-windows.txt").write_text(adb("shell", "dumpsys", "window", "-a"))
            shot("keyboard-controls.png")
            created = state["createdWindows"]
            for _ in range(10):
                time.sleep(0.3)
                sample = command("state")
                check(sample.get("visible") and sample.get("expanded") and not sample.get("startEnabled")
                      and sample["createdWindows"] == created,
                      "Expanded keyboard controls flickered or enabled input")
            adb("shell", "input", "keyevent", 4)
            end = time.monotonic() + 10
            while time.monotonic() < end:
                if not re.search(r"mInputShown=true", adb("shell", "dumpsys", "input_method")):
                    break
                time.sleep(0.25)
            else:
                raise AssertionError("The real keyboard did not hide")
            for _ in range(8):
                time.sleep(0.25)
                sample = command("state")
                check(sample.get("visible") and sample["createdWindows"] == created,
                      "Controls flickered/recreated after keyboard hiding")
            state = wait_controls("Keyboard hiding did not restore a safe, manually startable panel",
                                  lambda s: not s.get("keyboardVisible") and s.get("startEnabled"))
            check(all(abs(a - b) <= 2 for a, b in zip(state["bounds"], full_panel_bounds)),
                  "Keyboard clamping permanently changed the user's control position")
            marker_at(state, expected_point, "Marker restored after keyboard hidden")
            (output / "keyboard-hidden-state.json").write_text(json.dumps(state, ensure_ascii=False, indent=2))
            shot("keyboard-hidden-controls.png")
            check(counter()["count"] == 3 and counter()["pid"] == native_pid,
                  "Keyboard transitions resumed clicks or restarted the target")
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
        print(f"PASS real ClickerOverlay {args.backend}: {assertions} assertions; "
              f"host/target PIDs preserved; no repeated grant")
    except Exception:
        shot("failure.png")
        try:
            save_state("failure-state.json", command("state"))
        except Exception:
            pass
        raise
    finally:
        try:
            command("disable")
        except Exception:
            pass


if __name__ == "__main__":
    main()
