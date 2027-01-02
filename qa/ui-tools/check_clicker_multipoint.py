#!/usr/bin/env python3
"""Real Lab clicker QA for compact controls, persistent points, point transitions,
press duration, floating settings and profile load/save, plus ordered multi-point runs.

Only an emulator, the fixed Lab package, the DUMP-protected fixed QA receiver and the
fixed native counter probe are used. Authorization must already exist through visible
system UI. No secure-setting writes, grants, package changes or arbitrary targets.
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
    parser.add_argument("--output", default="build/qa/clicker-compact-multipoint-evidence")
    parser.add_argument("--backend", choices=("accessibility", "shizuku"), default="accessibility")
    parser.add_argument("--keyboard", action="store_true")
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        raise SystemExit("Refusing to drive a non-emulator device")
    output = pathlib.Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    assertions = 0
    animation_frames = {}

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

    def wait(predicate, message, timeout=22, interval=0.28):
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

    def resumed_activity():
        text = adb("shell", "dumpsys", "activity", "activities")
        for line in text.splitlines():
            if any(key in line for key in ("mResumedActivity:", "topResumedActivity=", "ResumedActivity:")):
                return line.strip()
        return ""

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

    def marker_centers(state):
        markers = state.get("markers") or []
        centers = []
        for bounds in markers:
            if not bounds or len(bounds) != 4:
                return None
            centers.append(((bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2))
        return centers

    def check_markers(state, points, message):
        centers = marker_centers(state)
        check(centers is not None and len(centers) == len(points), f"{message}: marker count {centers} vs {points}")
        for i, ((mx, my), point_value) in enumerate(zip(centers, points)):
            check(abs(mx - point_value["x"]) <= 2 and abs(my - point_value["y"]) <= 2,
                  f"{message}: marker {i + 1} center {mx},{my} != point {point_value}")

    def controls_ready(s):
        bounds = s.get("bounds")
        return (s.get("expanded") and not s.get("transitioning") and bounds and len(bounds) == 4
                and 52 * density <= bounds[2] - bounds[0] <= 64 * density
                and bounds[3] - bounds[1] >= 250 * density
                and all(s.get(key) and len(s[key]) == 4 for key in
                        ("startBounds", "foldBounds", "closeBounds", "addBounds", "removeBounds", "settingsBounds")))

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

    def wait_controls(message, predicate=lambda s: True, require_markers=None, timeout=22):
        previous = None

        def settled(s):
            nonlocal previous
            if not controls_ready(s) or marker_animating(s) or not predicate(s):
                previous = None
                return False
            if require_markers is not None:
                markers = s.get("markers")
                if not markers or len(markers) != require_markers or any(not m for m in markers):
                    previous = None
                    return False
            controls = tuple(tuple(s[key]) for key in
                             ("bounds", "startBounds", "addBounds", "removeBounds", "settingsBounds", "foldBounds", "closeBounds"))
            markers_value = tuple(tuple(m) for m in (s.get("markers") or [])) if require_markers is not None else ()
            stable = previous is not None and controls == previous[0] and markers_value == previous[1]
            previous = (controls, markers_value)
            return stable

        return wait(settled, message, timeout=timeout, interval=0.2)

    def poll_transition(message, predicate, timeout=12):
        """Require a real transient marker state and a settled end state."""
        saw = False
        end = time.monotonic() + timeout
        last = None
        while time.monotonic() < end:
            last = command("state")
            if marker_animating(last):
                saw = True
            if predicate(last) and not marker_animating(last) and not last.get("transitioning"):
                check(saw, f"{message}: no real intermediate transition state was observed")
                return last
            time.sleep(0.02)
        raise AssertionError(f"{message}; transition_seen={saw}; last={last}")

    def settings_views(state):
        return state.get("settingsViews") or []

    def find_settings_view(state, description, prefix=False):
        for item in settings_views(state):
            desc = item.get("desc") or ""
            if (prefix and desc.startswith(description)) or (not prefix and desc == description):
                if item.get("bounds"):
                    return item
        raise AssertionError(f"Settings view not found: {description} in {[v.get('desc') for v in settings_views(state)]}")

    def tap_settings(description, prefix=False):
        state = wait(lambda s: s.get("settingsOpen"), "Floating settings did not stay open")
        item = find_settings_view(state, description, prefix)
        tap(*point(item["bounds"]))
        time.sleep(0.12)

    def tap_profile_row(description):
        for _ in range(10):
            state = command("state")
            window = state.get("settingsWindowBounds")
            item = find_settings_view(state, description)
            bounds = item["bounds"]
            if window and window[1] + 12 <= (bounds[1] + bounds[3]) / 2 <= window[3] - 12:
                tap(*point(bounds))
                return
            if not window:
                raise AssertionError("Floating settings window bounds missing while scrolling list")
            sidebar_x = window[0] + 5
            if (bounds[1] + bounds[3]) / 2 > window[3] - 12:
                adb("shell", "input", "swipe", sidebar_x, round(window[3] - 55),
                    sidebar_x, round(window[1] + 95), 450)
            else:
                adb("shell", "input", "swipe", sidebar_x, round(window[1] + 95),
                    sidebar_x, round(window[3] - 55), 450)
            time.sleep(0.35)
        raise AssertionError(f"Could not scroll floating settings profile row into view: {description}")

    def settings_field_text(state, prefix):
        for item in settings_views(state):
            desc = item.get("desc") or ""
            if desc.startswith(prefix) and item.get("bounds"):
                return item.get("text", "")
        return None

    def extract_video(remote, name, time_limit=7):
        local = output / f"{name}.mp4"
        adb("pull", remote, local)
        adb("shell", "rm", "-f", remote)
        frames_dir = output / f"{name}-frames"
        if frames_dir.exists():
            for old in frames_dir.glob("frame-*.png"):
                old.unlink()
        frames_dir.mkdir(exist_ok=True)
        result = subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(local),
                                 str(frames_dir / "frame-%03d.png")],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        check(result.returncode == 0, f"Could not extract {name} frames: {result.stderr.decode(errors='replace')}")
        frames = sorted(frames_dir.glob("frame-*.png"))
        animation_frames[name] = len(frames)
        check(len(frames) >= 8, f"{name} produced too few real frames: {len(frames)}")
        (output / f"{name}-frames.txt").write_text(
            f"video={local.name}\nframes={len(frames)}\n" + "\n".join(f.name for f in frames) + "\n")

    def wait_keyboard(shown):
        end = time.monotonic() + 10
        while time.monotonic() < end:
            text = adb("shell", "dumpsys", "input_method")
            if ("mInputShown=true" in text) == shown:
                return
            time.sleep(0.2)
        raise AssertionError(f"Real target keyboard did not {'appear' if shown else 'hide'}")

    try:
        command("use-" + args.backend)
        state = command("state")
        check(state.get("granted"), f"Manually authorize the selected {args.backend} backend through system UI first")
        check(state.get("serviceLabel") == "空叶定位（测试） · 连点器", "Lab service label was not identified")
        density_text = adb("shell", "wm", "density")
        densities = re.findall(r"(?:Physical|Override) density: (\d+)", density_text)
        density = int(densities[-1]) / 160.0
        size_text = adb("shell", "wm", "size")
        sizes = re.findall(r"(?:Physical|Override) size: (\d+)x(\d+)", size_text)
        width, height = map(int, sizes[-1])
        top = round(24 * density)
        expected_points = [
            {"x": 64 * density, "y": top + 164 * density},
            {"x": 224 * density, "y": top + 164 * density},
        ]

        command("enable")
        if args.backend == "accessibility":
            state = wait(lambda s: s.get("connected"), "System-authorized service did not connect")
            pid = state["pid"]
        command("launch")
        wait_focus(f"{PROBE}/")
        check(counter()["count"] == 0 and counter()["control"] == 0, "Initial probe counters were not reset")
        check(command("acquire").get("token", 0) > 0, "Explicit already-foreground launch was not accepted")
        if args.backend == "shizuku":
            state = wait(lambda s: s.get("connected"), "Explicit Shizuku runtime did not connect")
            pid = state["pid"]
        state = wait(lambda s: s.get("visible") and not s.get("expanded"),
                     "Already-foreground target never received the default capsule entry")
        check(abs(state["bounds"][2] - state["bounds"][0] - 48 * density) <= 2
              and abs(state["bounds"][3] - state["bounds"][1] - 48 * density) <= 2,
              "Default entry did not retain the full 48dp touch window")
        check(state["pid"] == pid, "Displaying controls restarted the host process")

        # Points stay visible while the panel is collapsed.
        command("prepare-two")
        state = wait(lambda s: s.get("visible") and not s.get("expanded") and s.get("pointCount") == 2
                     and len(s.get("markers") or []) == 2 and not marker_animating(s),
                     "Collapsed controls did not keep both click points")
        check_markers(state, expected_points, "Collapsed persistent markers")
        save_state("collapsed-two-state.json", state)
        shot("collapsed-two-markers.png")
        check(counter()["count"] == 0, "Preparing persistent points clicked the target")

        # Expand transition recording plus steady compact icon bar.
        remote_video = "/data/local/tmp/clicker-compact-expand.mp4"
        adb("shell", "rm", "-f", remote_video)
        recorder = subprocess.Popen([args.adb, "-s", args.serial, "shell", "screenrecord", "--bit-rate", "4000000",
                                     "--time-limit", "4", remote_video], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        time.sleep(0.4)
        tap(*point(state["bounds"]))
        expanded_state = wait_controls("Tapping the bubble did not lay out stable compact controls with two points",
                                       lambda s: s.get("pointCount") == 2 and s.get("startEnabled")
                                       and 52 * density <= s["bounds"][2] - s["bounds"][0] <= 64 * density
                                       and "settingsBounds" in s, require_markers=2)
        check_markers(expanded_state, expected_points, "Expanded two-point markers")
        save_state("expanded-two-state.json", expanded_state)
        shot("expanded-compact-two-points.png")
        time.sleep(0.5)
        rec_out, rec_err = recorder.communicate(timeout=12)
        check(recorder.returncode == 0, f"expand screenrecord failed: {rec_err.decode(errors='replace')}")
        extract_video(remote_video, "expand-transition", time_limit=4)

        # Tapping another real target control must not hide controls/points (non-Activity event regression).
        other_x, other_y = 185 * density, top + 324 * density
        # If the restored panel overlaps the chosen point, pick another free point inside the fixed control.
        panel_bounds = expanded_state["bounds"]
        candidates = [(185 * density, other_y), (240 * density, other_y), (295 * density, other_y)]
        for cx, cy in candidates:
            if not (panel_bounds[0] <= cx <= panel_bounds[2] and panel_bounds[1] <= cy <= panel_bounds[3]):
                other_x, other_y = cx, cy
                break
        tap(other_x, other_y)
        state = wait(lambda s: counter().get("control", 0) >= 1,
                     "Target other control did not receive the real tap")
        time.sleep(0.5)
        state = command("state")
        check(state.get("visible") and state.get("expanded") and state.get("pointCount") == 2,
              f"Target other-control tap hid the panel/points: {state.get('status')}")
        check_markers(state, expected_points, "Markers after tapping another target control")
        check(counter()["count"] == 0, "Non-point target control tap was also counted as a click point")
        save_state("after-target-other-control-state.json", state)
        shot("after-target-other-control.png")

        # Marker create / select / delete transitions, recorded and sampled.
        command("prepare-two")
        state = wait_controls("Two-point reset before marker transitions failed",
                              lambda s: s.get("pointCount") == 2 and s.get("startEnabled"), require_markers=2)
        check_markers(state, expected_points, "Markers before transitions")
        remote_video = "/data/local/tmp/clicker-compact-markers.mp4"
        adb("shell", "rm", "-f", remote_video)
        recorder = subprocess.Popen([args.adb, "-s", args.serial, "shell", "screenrecord", "--bit-rate", "5000000",
                                     "--time-limit", "7", remote_video], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        time.sleep(0.5)
        # Add point (creation transition).
        tap(*point(state["addBounds"]))
        added = poll_transition("Adding a point did not produce a real creation transition",
                                lambda s: s.get("pointCount") == 3 and len(s.get("markers") or []) == 3)
        check(added["points"][0]["x"] == expected_points[0]["x"] and added["points"][1]["x"] == expected_points[1]["x"],
              "Adding a point changed an existing point")
        check_markers(added, added["points"], "Three markers after add")
        check(counter()["count"] == 0, "Adding a point clicked the target")
        shot("point-added.png")
        # Select point 1, then point 2 (selection transitions).
        centers = marker_centers(added)
        tap(*centers[0])
        selected = poll_transition("Selecting point 1 did not animate selection",
                                   lambda s: s.get("selectedPoint") == 0 and len(s.get("markers") or []) == 3)
        check(abs(selected["markerStates"][0]["selection"] - 1.0) < 0.02, "Point 1 was not selected")
        shot("point-1-selected.png")
        tap(*centers[1])
        selected = poll_transition("Selecting point 2 did not animate selection",
                                   lambda s: s.get("selectedPoint") == 1 and len(s.get("markers") or []) == 3)
        check(abs(selected["markerStates"][1]["selection"] - 1.0) < 0.02, "Point 2 was not selected")
        shot("point-2-selected.png")
        # Delete selected point 2 (exit transition + relabel of point 3).
        tap(*point(selected["removeBounds"]))
        deleted = poll_transition("Deleting selected point did not produce a real exit transition",
                                  lambda s: s.get("pointCount") == 2 and len(s.get("markers") or []) == 2)
        check(deleted["points"][0]["x"] == expected_points[0]["x"]
              and deleted["points"][0]["y"] == expected_points[0]["y"], "Deleting point 2 moved point 1")
        check(deleted["markerStates"][0]["number"] == 1 and deleted["markerStates"][1]["number"] == 2,
              "Remaining markers were not relabelled 1,2")
        check_markers(deleted, deleted["points"], "Markers after delete")
        check(counter()["count"] == 0, "Selecting/deleting markers passed touches to the target")
        shot("point-deleted.png")
        rec_out, rec_err = recorder.communicate(timeout=15)
        check(recorder.returncode == 0, f"marker screenrecord failed: {rec_err.decode(errors='replace')}")
        extract_video(remote_video, "marker-transitions", time_limit=7)

        # Floating settings: each selected point owns press/interval/offset; count stays global.
        command("prepare-two")
        state = wait_controls("Two-point reset before floating settings failed",
                              lambda s: s.get("pointCount") == 2 and s.get("startEnabled"), require_markers=2)
        check_markers(state, expected_points, "Markers before settings")
        check(state.get("pressDurationMs") == 1 and state.get("intervalMs") == 100
              and state.get("offsetRadiusPx") == 0 and state.get("clickCount") == 4,
              "Profile global defaults were not 1ms/100ms/0px/count4")
        for item in state["points"]:
            check(not item.get("ownParameters") and item.get("pressDurationMs") == 1
                  and item.get("intervalMs") == 100 and item.get("offsetRadiusPx") == 0,
                  "Fresh point did not inherit global defaults")
        centers = marker_centers(state)
        tap(*centers[0])
        state = wait(lambda s: s.get("selectedPoint") == 0 and not marker_animating(s),
                     "Selecting point 1 before floating settings failed")
        tap(*point(state["settingsBounds"]))
        state = wait(lambda s: s.get("settingsOpen") and s.get("settingsWindowBounds"),
                     "Floating settings did not open over the target")
        check("ClickerSettingsActivity" not in resumed_activity(),
              "Floating settings jumped back to the host Activity")
        check("ClickerProbeActivity" in resumed_activity(), "Target Activity was not resumed behind floating settings")
        title = find_settings_view(state, "点击点 1", prefix=True)
        check("悬浮设置" in title.get("desc", ""), f"Settings title did not show selected point 1: {title}")
        check(settings_field_text(state, "按压时长（") == "1", "Point 1 default press duration was not 1ms")
        check(settings_field_text(state, "完成后间隔（") == "100", "Point 1 default interval was not 100ms")
        check(settings_field_text(state, "偏移半径（") == "0", "Point 1 default radius was not 0px")
        save_state("settings-point-a-open-state.json", state)
        shot("floating-settings-point-a-open.png")

        def set_field(prefix, digits):
            tap_settings(prefix, prefix=True)
            tap_settings("清空当前数值")
            for digit in digits:
                tap_settings(f"数字 {digit}")
            state = wait(lambda s: settings_field_text(s, prefix) == str(int(digits)), f"Field {prefix} not set to {digits}")
            return state

        # Point A: 250ms press, 120ms interval, 0px offset.
        set_field("按压时长（", "250")
        set_field("完成后间隔（", "120")
        check(settings_field_text(command("state"), "偏移半径（") == "0", "Point A radius was not kept 0px")
        before_save = counter()
        tap_settings("另存为方案")
        saved_a = wait(lambda s: s.get("profileId") and s.get("pointCount") == 2
                       and s["points"][0]["pressDurationMs"] == 250
                       and s["points"][0]["intervalMs"] == 120
                       and s["points"][0]["offsetRadiusPx"] == 0
                       and s["points"][0]["ownParameters"],
                       "Save-as did not persist point A independent parameters")
        saved_name = saved_a["profileName"]
        saved_id = saved_a["profileId"]
        check(saved_a["points"][1]["pressDurationMs"] == 1 and saved_a["points"][1]["intervalMs"] == 100
              and saved_a["points"][1]["offsetRadiusPx"] == 0 and not saved_a["points"][1]["ownParameters"],
              "Editing point A changed unconfigured point B")
        check(saved_a.get("pressDurationMs") == 1 and saved_a.get("intervalMs") == 100
              and saved_a.get("offsetRadiusPx") == 0 and saved_a.get("clickCount") == 4,
              "Editing point A changed global profile defaults")
        profile_a = next((p for p in saved_a.get("profiles") or [] if p["id"] == saved_id), None)
        check(profile_a is not None and profile_a["points"][0]["pressDurationMs"] == 250
              and profile_a["points"][1]["pressDurationMs"] == 1
              and not profile_a["points"][1]["ownParameters"],
              "Saved-as profile did not store point A override only")
        check(saved_a.get("settingsOpen") and not saved_a.get("running"), "Save-as closed settings or started clicking")
        check(counter()["count"] == before_save["count"], "Save-as clicked the target")
        save_state("settings-saved-a-state.json", saved_a)
        shot("floating-settings-point-a-saved.png")

        # Close, select point B, reopen: B still inherits global 1ms/100ms/0px.
        tap_settings("关闭悬浮设置")
        wait(lambda s: not s.get("settingsOpen") and s.get("expanded"), "Closing settings after point A failed")
        state = wait_controls("Panel not interactive after closing point A settings",
                              lambda s: s.get("startEnabled") and s.get("pointCount") == 2, require_markers=2)
        tap(*marker_centers(state)[1])
        state = wait(lambda s: s.get("selectedPoint") == 1 and not marker_animating(s),
                     "Selecting point 2 before floating settings failed")
        tap(*point(state["settingsBounds"]))
        state = wait(lambda s: s.get("settingsOpen") and s.get("settingsWindowBounds"),
                     "Floating settings did not reopen for point B")
        title = find_settings_view(state, "点击点 2", prefix=True)
        check("悬浮设置" in title.get("desc", ""), f"Settings title did not show selected point 2: {title}")
        check(settings_field_text(state, "按压时长（") == "1"
              and settings_field_text(state, "完成后间隔（") == "100"
              and settings_field_text(state, "偏移半径（") == "0",
              f"Unconfigured point B did not inherit global defaults: {state.get('settingsViews')}")
        save_state("settings-point-b-open-state.json", state)
        shot("floating-settings-point-b-open.png")

        # Point B: 100ms press, 300ms interval, 6px offset.
        set_field("按压时长（", "100")
        set_field("完成后间隔（", "300")
        set_field("偏移半径（", "6")
        tap_settings("保存/更新")
        updated = wait(lambda s: s.get("profileId") == saved_id and s.get("profileName") == saved_name
                       and s["points"][0]["pressDurationMs"] == 250 and s["points"][0]["intervalMs"] == 120
                       and s["points"][0]["offsetRadiusPx"] == 0 and s["points"][0]["ownParameters"]
                       and s["points"][1]["pressDurationMs"] == 100 and s["points"][1]["intervalMs"] == 300
                       and s["points"][1]["offsetRadiusPx"] == 6 and s["points"][1]["ownParameters"],
                       "Save/update did not store independent parameters on both points")
        check(updated.get("pressDurationMs") == 1 and updated.get("intervalMs") == 100
              and updated.get("offsetRadiusPx") == 0 and updated.get("clickCount") == 4,
              "Point setting edit changed global defaults/count")
        check(sum(1 for p in updated.get("profiles") or [] if p["id"] == saved_id) == 1,
              "Save/update created a duplicate profile")
        profile_ab = next(p for p in updated.get("profiles") or [] if p["id"] == saved_id)
        check(profile_ab["points"][0]["pressDurationMs"] == 250 and profile_ab["points"][1]["pressDurationMs"] == 100
              and profile_ab["points"][1]["intervalMs"] == 300 and profile_ab["points"][1]["offsetRadiusPx"] == 6,
              "Stored profile did not receive both independent point parameters")
        check(not updated.get("running") and counter()["count"] == before_save["count"],
              "Save/update started clicking")
        save_state("settings-updated-points-state.json", updated)
        shot("floating-settings-point-b-updated.png")

        # Unsaved edit then load resets both points' independent parameters.
        set_field("按压时长（", "500")
        tap_settings("加载方案")
        listed = wait(lambda s: s.get("settingsOpen") and any(
            (v.get("desc") or "").endswith("加载方案") and (v.get("desc") or "").startswith(saved_name)
            for v in settings_views(s)), "Floating load list did not show the saved profile")
        save_state("settings-load-list-state.json", listed)
        shot("floating-settings-load-list.png")
        tap_profile_row(f"{saved_name}，加载方案")
        loaded = wait(lambda s: s.get("settingsOpen") and s.get("profileId") == saved_id
                      and s["points"][0]["pressDurationMs"] == 250 and s["points"][0]["intervalMs"] == 120
                      and s["points"][0]["offsetRadiusPx"] == 0
                      and s["points"][1]["pressDurationMs"] == 100 and s["points"][1]["intervalMs"] == 300
                      and s["points"][1]["offsetRadiusPx"] == 6
                      and settings_field_text(s, "按压时长（") == "100"
                      and settings_field_text(s, "完成后间隔（") == "300"
                      and settings_field_text(s, "偏移半径（") == "6",
                      "Floating load did not restore both points' independent values")
        check("ClickerSettingsActivity" not in resumed_activity(), "Load jumped to host Activity")
        check(counter()["count"] == before_save["count"], "Floating profile operations clicked the target")
        save_state("settings-loaded-points-state.json", loaded)
        shot("floating-settings-loaded.png")

        # Save-as again keeps both point overrides; close with the new current plan for the run.
        tap_settings("另存为方案")
        saved_copy = wait(lambda s: s.get("profileId") and s.get("profileId") != saved_id
                          and s["points"][0]["pressDurationMs"] == 250 and s["points"][0]["intervalMs"] == 120
                          and s["points"][1]["pressDurationMs"] == 100 and s["points"][1]["intervalMs"] == 300
                          and s["points"][1]["offsetRadiusPx"] == 6,
                          "Second save-as lost independent point parameters")
        copy_id = saved_copy["profileId"]
        copy_name = saved_copy["profileName"]
        check(copy_name != saved_name and saved_copy.get("pressDurationMs") == 1
              and saved_copy.get("intervalMs") == 100 and saved_copy.get("offsetRadiusPx") == 0,
              "Second save-as changed global defaults or reused name")
        profile_copy = next((p for p in saved_copy.get("profiles") or [] if p["id"] == copy_id), None)
        check(profile_copy is not None and profile_copy["points"][0]["pressDurationMs"] == 250
              and profile_copy["points"][1]["pressDurationMs"] == 100
              and profile_copy["points"][1]["offsetRadiusPx"] == 6,
              "Second saved profile did not keep independent point values")
        save_state("settings-saved-copy-state.json", saved_copy)
        tap_settings("关闭悬浮设置")
        closed = wait(lambda s: not s.get("settingsOpen") and s.get("expanded") and s.get("pointCount") == 2
                      and s.get("profileId") == copy_id,
                      "Closing floating settings did not restore the compact panel")
        check(closed["points"][0]["pressDurationMs"] == 250 and closed["points"][0]["intervalMs"] == 120
              and closed["points"][1]["pressDurationMs"] == 100 and closed["points"][1]["intervalMs"] == 300
              and closed["points"][1]["offsetRadiusPx"] == 6,
              "Closing floating settings changed independent point parameters")
        wait_controls("Controls were not interactive after closing floating settings",
                      lambda s: s.get("startEnabled") and s.get("pointCount") == 2, require_markers=2)

        # Run: A(250ms press, 120ms interval) -> B(100ms press, 300ms interval) -> A -> B.
        before_run = counter()
        state = command("state")
        tap(*point(state["startBounds"]))
        end = time.monotonic() + 18
        while time.monotonic() < end and not count_is(before_run["count"] + 4):
            time.sleep(0.25)
        sample = counter()
        check(sample["count"] == before_run["count"] + 4,
              f"Independent point profile did not deliver four real clicks: {sample}")
        order = sample["order"][-4:]
        check(order == ["A", "B", "A", "B"], f"Ordered multi-point order was not A,B,A,B: {sample}")
        times = sample["times"][-4:]
        gaps = [times[i + 1] - times[i] for i in range(3)]
        # A completes, waits A.interval 120ms, B press 100ms => ~220ms (+ overhead).
        # B completes, waits B.interval 300ms, A press 250ms => ~550ms (+ overhead).
        check(gaps[0] >= 170 and gaps[2] >= 170 and gaps[0] < 1000 and gaps[2] < 1000,
              f"A->B gaps did not include A interval 120ms + B press 100ms: {gaps}")
        check(gaps[1] >= 500 and gaps[1] < 1500,
              f"B->A gap did not include B interval 300ms + A press 250ms: {gaps}")
        check(gaps[1] >= gaps[0] + 150 and gaps[1] >= gaps[2] + 150,
              f"Distinct point timings were not reflected in event gaps: {gaps}")
        native_pid = sample["pid"]
        time.sleep(1.0)
        check(counter()["count"] == sample["count"], "Finite run continued clicking after completion")
        state = wait(lambda s: not s.get("running") and s.get("completed") == 4,
                     "Run did not finish with four completed clicks")
        check(isinstance(state.get("panelViews"), list)
              and not any(v.get("text", "").strip() for v in state["panelViews"]),
              "Icon toolbar displayed a click count or other text")
        check(state.get("visible") and state.get("expanded") and len(state.get("markers") or []) == 2,
              "Points/panel disappeared after finite run")
        check_markers(state, state["points"], "Markers after finite run")
        save_state("run-complete-state.json", {**state, "timingGapsMs": gaps})
        shot("run-complete-compact.png")

        # Drag A and delete B: independent parameters must survive both operations.
        drag_target_x = expected_points[0]["x"] + 20 * density
        drag_target_y = expected_points[0]["y"]
        adb("shell", "input", "swipe", round(expected_points[0]["x"]), round(expected_points[0]["y"]),
            round(drag_target_x), round(drag_target_y), 650)
        dragged_point = wait(lambda s: abs(s["points"][0]["x"] - drag_target_x) <= 4
                             and abs(s["points"][0]["y"] - drag_target_y) <= 4,
                             "Dragging configured point A failed after run")
        check(dragged_point["points"][0]["pressDurationMs"] == 250
              and dragged_point["points"][0]["intervalMs"] == 120
              and dragged_point["points"][0]["offsetRadiusPx"] == 0
              and dragged_point["points"][0]["ownParameters"]
              and dragged_point["points"][1]["pressDurationMs"] == 100
              and dragged_point["points"][1]["intervalMs"] == 300
              and dragged_point["points"][1]["offsetRadiusPx"] == 6,
              "Dragging point A lost independent parameters")
        tap(*marker_centers(dragged_point)[1])
        selected_b = wait(lambda s: s.get("selectedPoint") == 1 and not marker_animating(s),
                          "Selecting point B before delete failed")
        tap(*point(selected_b["removeBounds"]))
        after_delete = wait(lambda s: s.get("pointCount") == 1 and len(s.get("markers") or []) == 1
                            and not marker_animating(s),
                            "Deleting point B did not leave point A")
        check(after_delete["points"][0]["pressDurationMs"] == 250
              and after_delete["points"][0]["intervalMs"] == 120
              and after_delete["points"][0]["offsetRadiusPx"] == 0
              and after_delete["points"][0]["ownParameters"],
              "Deleting point B lost point A independent parameters")
        check(counter()["count"] == sample["count"] and counter()["pid"] == native_pid,
              "Drag/delete of configured points clicked or restarted the target")
        save_state("point-parameters-preserved-state.json", after_delete)
        shot("point-parameters-preserved.png")

        # Start/pause merged button transition and pause lock stability (no auto-resume).
        command("prepare-two")
        state = wait_controls("Two-point reset before pause test failed",
                              lambda s: s.get("pointCount") == 2 and s.get("startEnabled"), require_markers=2)
        pause_baseline = counter()["count"]
        remote_video = "/data/local/tmp/clicker-compact-start-pause.mp4"
        adb("shell", "rm", "-f", remote_video)
        recorder = subprocess.Popen([args.adb, "-s", args.serial, "shell", "screenrecord", "--bit-rate", "4000000",
                                     "--time-limit", "4", remote_video], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        time.sleep(0.4)
        tap(*point(state["startBounds"]))
        running_state = wait(lambda s: s.get("running") and s.get("startEnabled"),
                             "Merged start button did not enter running state with pause available")
        shot("running-pause-button.png")
        tap(*point(running_state["startBounds"]))
        paused = wait(lambda s: not s.get("running") and not s.get("inFlight"),
                      "Merged pause button did not pause and release the input lock")
        paused_count = counter()["count"]
        time.sleep(1.1)
        check(counter()["count"] == paused_count, "Paused run resumed or continued clicking")
        paused_state = command("state")
        check(not paused_state.get("running") and paused_state.get("visible") and len(paused_state.get("markers") or []) == 2,
              "Pause removed persistent markers or restarted playback")
        save_state("paused-state.json", paused_state)
        shot("paused-compact.png")
        rec_out, rec_err = recorder.communicate(timeout=12)
        check(recorder.returncode == 0, f"start/pause screenrecord failed: {rec_err.decode(errors='replace')}")
        extract_video(remote_video, "start-pause-feedback", time_limit=4)

        # Collapse keeps points; drag one into the old panel area; re-expand still shows it.
        command("prepare-two")
        state = wait_controls("Two-point reset before collapse test failed",
                              lambda s: s.get("pointCount") == 2 and s.get("startEnabled"), require_markers=2)
        check_markers(state, expected_points, "Markers before collapse")
        old_panel = state["bounds"]
        tap(*point(state["foldBounds"]))
        folded = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning") and len(s.get("markers") or []) == 2
                      and not marker_animating(s), "Folding removed persistent markers")
        check_markers(folded, expected_points, "Markers while folded")
        check(abs(folded["bounds"][2] - folded["bounds"][0] - 48 * density) <= 2,
              "Folded entry lost its full touch window")
        save_state("folded-persistent-state.json", folded)
        shot("folded-persistent-markers.png")
        target_x = (old_panel[0] + old_panel[2]) / 2
        target_y = old_panel[1] + 0.62 * (old_panel[3] - old_panel[1])
        check(old_panel[0] <= target_x <= old_panel[2] and old_panel[1] <= target_y <= old_panel[3],
              "Old panel area target was outside the collapsed panel")
        adb("shell", "input", "swipe", round(expected_points[0]["x"]), round(expected_points[0]["y"]),
            round(target_x), round(target_y), 700)
        moved = wait(lambda s: s.get("pointCount") == 2 and abs(s["points"][0]["x"] - target_x) <= 6
                     and abs(s["points"][0]["y"] - target_y) <= 6,
                     "Marker could not be dragged into the old panel area while folded")
        check(not moved.get("expanded") and len(moved.get("markers") or []) == 2,
              "Dragging a folded marker reopened/removed controls")
        check_markers(moved, moved["points"], "Markers after dragging into old panel area")
        save_state("dragged-old-panel-state.json", moved)
        shot("collapsed-dragged-old-panel.png")
        tap(*point(moved["bounds"]))
        reexpanded = wait_controls("Re-expanding after dragging into the old panel area failed",
                                   lambda s: s.get("pointCount") == 2 and s.get("startEnabled"), require_markers=2)
        check_markers(reexpanded, reexpanded["points"], "Markers after re-expand")
        check(abs(reexpanded["points"][0]["x"] - target_x) <= 6,
              "Re-expanding moved or removed the dragged point")
        save_state("reexpanded-dragged-state.json", reexpanded)
        shot("reexpanded-after-drag.png")
        tap(*point(reexpanded["foldBounds"]))
        folded_again = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning") and len(s.get("markers") or []) == 2
                            and not marker_animating(s), "Second fold lost points")
        check_markers(folded_again, folded_again["points"], "Markers after second fold")
        tap(*point(folded_again["bounds"]))
        reexpanded2 = wait_controls("Second re-expand failed", lambda s: s.get("pointCount") == 2, require_markers=2)
        check(abs(reexpanded2["points"][0]["x"] - target_x) <= 6, "Point did not survive second expand/fold")

        if args.keyboard:
            command("prepare-two")
            state = wait_controls("Two-point reset before keyboard failed",
                                  lambda s: s.get("pointCount") == 2 and s.get("startEnabled"), require_markers=2)
            full_panel_bounds = state["bounds"]
            tap(*point(state["foldBounds"]))
            folded_kb = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning")
                             and len(s.get("markers") or []) == 2 and not marker_animating(s),
                             "Fold before keyboard did not restore entry")
            tap(width / 2, top + 254 * density)
            wait_keyboard(True)
            kb_state = wait(lambda s: s.get("visible") and not s.get("expanded") and s.get("keyboardVisible")
                            and s.get("safe") and s["bounds"][3] <= s["safe"][3] + 1,
                            "Keyboard appearance did not keep folded entry inside the compressed safe area")
            check(len(kb_state.get("markers") or []) == 2, "Keyboard hid persistent markers")
            created = kb_state["createdWindows"]
            for _ in range(10):
                time.sleep(0.25)
                sample = command("state")
                check(sample.get("visible") and sample.get("keyboardVisible")
                      and sample.get("createdWindows") == created,
                      "Folded entry flickered/recreated while keyboard was shown")
                kb_state = sample
            save_state("keyboard-entry-state.json", kb_state)
            shot("keyboard-entry-compact.png")
            tap(*point(kb_state["bounds"]))
            kb_controls = wait_controls("Keyboard prevented opening stable, safely paused compact controls",
                                        lambda s: s.get("keyboardVisible") and not s.get("startEnabled")
                                        and "键盘" in s.get("status", ""), require_markers=2)
            check(kb_controls["bounds"][3] <= kb_controls["safe"][3] + 1,
                  "Compact controls remained below the compressed keyboard safe area")
            check(kb_controls["bounds"][2] - kb_controls["bounds"][0] <= 64 * density,
                  "Compact controls widened while keyboard was shown")
            check_markers(kb_controls, expected_points, "Markers while keyboard shown")
            save_state("keyboard-controls-state.json", kb_controls)
            shot("keyboard-controls-compact.png")
            created = kb_controls["createdWindows"]
            for _ in range(10):
                time.sleep(0.25)
                sample = command("state")
                check(sample.get("visible") and sample.get("expanded") and not sample.get("startEnabled")
                      and sample.get("createdWindows") == created,
                      "Expanded keyboard controls flickered or enabled input")
            adb("shell", "input", "keyevent", 4)
            wait_keyboard(False)
            restored = wait_controls("Keyboard hiding did not restore a safe startable panel",
                                     lambda s: not s.get("keyboardVisible") and s.get("startEnabled")
                                     and s.get("pointCount") == 2, require_markers=2)
            check(all(abs(a - b) <= 2 for a, b in zip(restored["bounds"], full_panel_bounds)),
                  "Keyboard clamping permanently changed the saved panel position")
            check_markers(restored, expected_points, "Markers restored after keyboard hidden")
            check(restored.get("createdWindows") == created,
                  "Keyboard hide recreated controls or markers")
            check(counter()["count"] == paused_count and counter()["pid"] == native_pid,
                  "Keyboard transitions resumed clicks or restarted the target")
            save_state("keyboard-hidden-state.json", restored)
            shot("keyboard-hidden-compact.png")

        state = command("state")
        if not state.get("expanded"):
            tap(*point(state["bounds"]))
            state = wait_controls("Re-expand before close failed", lambda s: True, require_markers=2)
        current_counter = counter()
        tap(*point(state["closeBounds"]))
        wait(lambda s: not s.get("visible"), "Visible Close did not end this session")
        check(counter()["count"] == current_counter["count"] and counter()["pid"] == native_pid,
              "Closing controls clicked or restarted the target")
        print(f"PASS ClickerMultiPoint {args.backend}: {assertions} assertions; "
              f"order=A,B,A,B; press=250ms interval=120ms; animation_frames={animation_frames}; "
              f"host/target PIDs preserved")
    except Exception:
        try:
            shot("failure.png")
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
