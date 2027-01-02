#!/usr/bin/env python3
"""Drive only the fixed Lab host settings: appearance, preview and backend crossfade.
No authorization shortcuts, arbitrary target, or production data operations.
"""
import argparse
import json
import pathlib
import re
import subprocess
import time

HOST = "com.kongye.sandbox.lab"
RECEIVER = f"{HOST}/io.virtualapp.clicker.ClickerQaReceiver"
OPS = {"state", "settings", "use-accessibility", "use-shizuku", "enable", "disable",
       "close", "launch", "acquire", "prepare-two"}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default="emulator-5580")
    parser.add_argument("--output", default="build/qa/clicker-settings-evidence")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-[0-9]+", args.serial):
        raise SystemExit("Refusing a non-emulator device")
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
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=40, check=True)
        return result.stdout if binary else result.stdout.decode(errors="replace")

    def command(op):
        if op not in OPS:
            raise AssertionError("Unsupported fixed operation")
        text = adb("shell", "am", "broadcast", "--receiver-foreground", "-n", RECEIVER, "--es", "op", op)
        match = re.search(r'Broadcast completed: result=(\d+), data="(.*)"', text)
        if not match or match[1] != "0":
            raise AssertionError(text)
        return json.loads(match[2])

    def wait(predicate, message):
        end = time.monotonic() + 25
        last = None
        while time.monotonic() < end:
            last = command("state")
            if predicate(last):
                check(True, message)
                return last
            time.sleep(0.15)
        raise AssertionError(f"{message}; last={last}")

    def save(name, value):
        (output / name).write_text(json.dumps(value, ensure_ascii=False, indent=2))

    def shot(name):
        (output / name).write_bytes(adb("exec-out", "screencap", "-p", binary=True))

    def center(bounds):
        return (bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2

    def tap(bounds):
        x, y = center(bounds)
        adb("shell", "input", "tap", round(x), round(y))

    def views(state):
        return state.get("settingsActivityViews") or []

    def click(description):
        # A long settings page or sheet may put a correctly labelled own control off-screen.
        for _ in range(12):
            state = command("state")
            matches = [v for v in views(state) if v.get("desc") == description and v.get("bounds")]
            footers = [v["bounds"][1] for v in views(state) if v.get("desc") == "保存配置" and v.get("bounds")]
            bottom = min(footers) - 8 if footers and description != "保存配置" else 580
            visible = [v for v in matches if 85 <= center(v["bounds"])[1] <= bottom and v.get("enabled")]
            if visible:
                before = visible[-1]["bounds"]
                time.sleep(0.3)
                stable = command("state")
                settled = [v for v in views(stable) if v.get("desc") == description and v.get("bounds")
                           and v.get("enabled") and all(abs(a - b) <= 2 for a, b in zip(v["bounds"], before))]
                if not settled:
                    continue
                tap(settled[-1]["bounds"])
                time.sleep(0.2)
                return
            if not matches:
                raise AssertionError(f"Own settings control missing: {description}; {[v.get('desc') for v in views(state)]}")
            y = center(matches[-1]["bounds"])[1]
            swipe_bottom = max(250, min(555, bottom - 20))
            if y > bottom:
                adb("shell", "input", "swipe", 28, round(swipe_bottom), 28, 190, 450)
            else:
                adb("shell", "input", "swipe", 28, 195, 28, round(swipe_bottom), 450)
            time.sleep(0.2)
        raise AssertionError("Could not scroll to own control: " + description)

    def open_settings():
        command("settings")
        return wait(lambda s: s.get("settingsActivityVisible") and not s.get("settingsPageTransitioning")
                    and bool(s.get("settingsActivityViews")), "Host settings did not become visible")

    def switch_to(description, expected):
        click("切换执行方式 →")
        state = wait(lambda s: any(v.get("desc") == description for v in views(s)), "Backend sheet did not open")
        matches = [v for v in views(state) if v.get("desc") == description and v.get("bounds")]
        tap(matches[-1]["bounds"])
        saw = False
        end = time.monotonic() + 12
        while time.monotonic() < end:
            state = command("state")
            progress = state.get("settingsPageTransitionProgress", 1)
            if state.get("settingsPageTransitioning") and 0 < progress < 1:
                saw = True
                save(f"transition-{expected}-intermediate.json", state)
                shot(f"transition-{expected}-intermediate.png")
            if state.get("backend") == expected and not state.get("settingsPageTransitioning"):
                check(saw, "Backend changed without a real intermediate crossfade")
                return state
            time.sleep(0.02)
        raise AssertionError("Backend transition did not settle")

    try:
        command("disable")
        command("use-accessibility")
        initial = open_settings()
        check(initial.get("appearanceSurface") in ("follow", "light", "dark"), "Invalid initial appearance")
        check(not initial.get("running"), "Opening settings started input")
        before = {k: initial.get(k) for k in ("points", "profiles", "pressDurationMs", "intervalMs", "clickCount")}
        click("悬浮窗外观与配色")
        state = wait(lambda s: any(v.get("desc") == "悬浮窗外观预览，不会执行点击" and v.get("bounds")
                                  and 85 <= v["bounds"][1] < 500 for v in views(s)),
                     "Appearance editor did not show a real preview")
        time.sleep(0.4)
        shot("appearance-open.png")
        click("深色面板")
        click("湖蓝")
        shot("appearance-dark-blue-preview.png")
        click("保存配置")
        state = wait(lambda s: s.get("appearanceSurface") == "dark" and s.get("appearanceAccent") == "blue"
                     and not s.get("settingsPageTransitioning"), "Appearance did not save")
        for key, value in before.items():
            if value is not None:
                check(state.get(key) == value, "Appearance changed input/profile state: " + key)
        save("appearance-saved.json", state)
        shot("appearance-saved.png")
        # Cancel a different draft: persisted preferences must not change.
        click("悬浮窗外观与配色")
        wait(lambda s: any(v.get("desc") == "薄荷绿" for v in views(s)), "Appearance reopen failed")
        click("薄荷绿")
        adb("shell", "input", "keyevent", 4)
        state = wait(lambda s: not any(v.get("desc") == "悬浮窗外观预览，不会执行点击" for v in views(s)),
                     "Appearance cancel did not close")
        check(state.get("appearanceSurface") == "dark" and state.get("appearanceAccent") == "blue",
              "Cancelling the appearance editor saved its draft")
        switch_to("Shizuku（可选，无需本应用无障碍）", "SHIZUKU")
        save("backend-shizuku-settled.json", command("state"))
        switch_to("无障碍（默认）", "ACCESSIBILITY")
        state = command("state")
        check(not state.get("settingsPageTransitioning") and not state.get("running"), "Backend change resumed input")
        # Show the same saved palette on the actual target overlay using authorized Shizuku.
        command("use-shizuku")
        command("enable")
        command("prepare-two")
        command("launch")
        check(command("acquire").get("token", 0) > 0, "Explicit target launch failed")
        state = wait(lambda s: s.get("visible") and not s.get("expanded") and not s.get("transitioning"),
                     "Saved appearance did not show a target capsule")
        check(state.get("appearanceSurface") == "dark" and state.get("appearanceAccent") == "blue",
              "Target launch lost saved appearance")
        shot("dark-blue-capsule.png")
        tap(state["bounds"])
        state = wait(lambda s: s.get("expanded") and not s.get("transitioning") and s.get("startEnabled"),
                     "Styled compact controls did not settle")
        check(not any(v.get("text", "").strip() for v in state.get("panelViews") or []), "Styled toolbar displayed count text")
        save("dark-blue-overlay.json", state)
        shot("dark-blue-overlay.png")
        print(f"PASS ClickerSettings: {assertions} assertions; saved/cancelled appearance; two real backend crossfades; target overlay palette")
    except Exception:
        try:
            shot("failure.png")
            save("failure-state.json", command("state"))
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
