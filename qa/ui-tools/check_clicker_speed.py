#!/usr/bin/env python3
"""Measure real, finite taps on the fixed Lab counter, not a claimed API frequency.

Only a disposable emulator, the DUMP-protected Lab bridge, and the fixed native
probe are allowed. Existing visible system/Manager authorization is required.
No grants, secure-setting writes, engine changes, or arbitrary target commands.
"""
import argparse
import json
import math
import pathlib
import re
import statistics
import subprocess
import tempfile
import time

HOST = "com.kongye.sandbox.lab"
PROBE = "com.kongye.sandboxprobe"
RECEIVER = f"{HOST}/io.virtualapp.clicker.ClickerQaReceiver"
OPS = {"use-accessibility", "use-shizuku", "enable", "disable", "close", "launch",
       "acquire", "state", "prepare-speed", "prepare-speed-baseline", "prepare-speed-unlimited"}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default="emulator-5580")
    parser.add_argument("--backend", choices=("accessibility", "shizuku"), required=True)
    parser.add_argument("--require-direct", action="store_true", help="Require a verified direct Shizuku input transport")
    parser.add_argument("--output", default="build/qa/clicker-capsule-speed-evidence")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-[0-9]+", args.serial):
        raise SystemExit("Refusing to drive a non-emulator device")
    output = pathlib.Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    assertions = 0
    samples = []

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
        if op not in OPS:
            raise AssertionError(f"Unsupported fixed operation: {op}")
        text = adb("shell", "am", "broadcast", "--receiver-foreground", "-n", RECEIVER, "--es", "op", op)
        match = re.search(r'Broadcast completed: result=(\d+), data="(.*)"', text)
        if not match or match.group(1) != "0":
            raise AssertionError(f"Lab bridge rejected {op}: {text}")
        return json.loads(match.group(2))

    def wait(predicate, message, timeout=30):
        end = time.monotonic() + timeout
        last = None
        while time.monotonic() < end:
            last = command("state")
            if predicate(last):
                check(True, message)
                return last
            time.sleep(0.3)
        raise AssertionError(f"{message}; last={last}")

    def counter(max_bytes=4096):
        with tempfile.TemporaryDirectory(prefix="clicker-speed-") as tmp:
            local = pathlib.Path(tmp) / "state.json"
            adb("pull", f"/sdcard/Android/data/{PROBE}/files/clicker_counter/state.json", local)
            if local.stat().st_size > max_bytes:
                raise AssertionError("Oversized fixed counter response")
            return json.loads(local.read_text())

    def save(name, value):
        (output / name).write_text(json.dumps(value, ensure_ascii=False, indent=2))

    def shot(name):
        (output / name).write_bytes(adb("exec-out", "screencap", "-p", binary=True))

    def center(bounds):
        return (bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2

    def tap(bounds):
        x, y = center(bounds)
        adb("shell", "input", "tap", round(x), round(y))

    def folded(s):
        return (s.get("visible") and not s.get("expanded") and not s.get("transitioning")
                and s.get("bounds") and s.get("capsuleBounds")
                and len(s.get("markers") or []) == 1 and not s.get("markerAnimating")
                and s.get("markerWindowTransitions", 0) == 0)

    def capsule(s):
        box, pill = s["bounds"], s["capsuleBounds"]
        density = (box[2] - box[0]) / 48
        check(abs(box[3] - box[1] - 48 * density) <= 2, "Capsule lost the full 48dp touch window")
        check(abs(pill[2] - pill[0] - 18 * density) <= 2
              and abs(pill[3] - pill[1] - 36 * density) <= 2, "Capsule dimensions changed")
        check(abs(pill[1] - box[1] - 6 * density) <= 2
              and abs(box[3] - pill[3] - 6 * density) <= 2, "Capsule vertical padding is uneven")
        gaps = [pill[0] - box[0], box[2] - pill[2]]
        check(min(gaps) >= 2 * density and abs(min(gaps) - 3 * density) <= 2,
              "Docked capsule was clipped or lost its outer margin")
        return density

    def toolbar(s):
        check(isinstance(s.get("panelViews"), list) and bool(s["panelViews"])
              and not any(v.get("text", "").strip() for v in s["panelViews"]),
              "Toolbar displayed a count or text instead of icons")
        check(all(s.get(k) for k in ("startBounds", "addBounds", "removeBounds", "settingsBounds",
                                    "foldBounds", "closeBounds")), "An icon control is missing")

    try:
        command("use-" + args.backend)
        initial = command("state")
        check(initial.get("granted"), "Authorize the selected backend through visible system UI first")
        check(initial.get("serviceLabel") == "空叶定位（测试） · 连点器", "Not the fixed Lab variant")
        host_pid = initial["pid"]
        command("enable")
        if args.backend == "accessibility":
            wait(lambda s: s.get("connected"), "Saved accessibility authorization did not connect")
        profiles_before = None
        for trial in range(1, 3):
            for label, interval in (("baseline", 100), ("fast", 1)):
                name = f"{label}-{trial}"
                command("close")
                command("prepare-speed-baseline" if label == "baseline" else "prepare-speed")
                command("launch")
                # Wait for the real probe focus, not merely startActivity's return.
                end = time.monotonic() + 15
                while time.monotonic() < end:
                    if any("mCurrentFocus=" in line and f"{PROBE}/" in line
                           for line in adb("shell", "dumpsys", "window").splitlines()):
                        break
                    time.sleep(0.3)
                else:
                    raise AssertionError("Fixed native probe never gained focus")
                check(command("acquire").get("token", 0) > 0, "Explicit fixed launch was rejected")
                state = wait(folded, "Prepared capsule and marker did not settle")
                check(state["pid"] == host_pid, "The host process restarted")
                if args.require_direct:
                    check(args.backend == "shizuku" and state.get("inputCapabilities") in (1, 2),
                          "Direct system input was not selected; cannot claim its speed")
                check(state.get("pressDurationMs") == 1 and state.get("intervalMs") == interval
                      and state.get("clickCount") == 40 and state.get("pointCount") == 1,
                      "The default/100ms comparison did not use the intended fixed settings")
                if profiles_before is None:
                    profiles_before = state.get("profiles")
                check(state.get("profiles") == profiles_before, "Speed setup rewrote saved profiles")
                density = capsule(state)
                if trial == 1 and label == "baseline":
                    size = adb("shell", "wm", "size")
                    width = int(re.findall(r"(?:Physical|Override) size: (\d+)x\d+", size)[-1])
                    for side, x in (("left", 24 * density), ("right", width - 24 * density)):
                        old_x, old_y = center(state["bounds"])
                        if abs(old_x - x) > 2:
                            adb("shell", "input", "swipe", round(old_x), round(old_y), round(x), round(old_y), 650)
                        state = wait(lambda s: folded(s) and abs(center(s["bounds"])[0] - x) <= 2,
                                     f"Capsule did not dock at the {side}")
                        # Dock animation can finish after the containing touch window reaches the edge.
                        time.sleep(0.3)
                        state = command("state")
                        capsule(state)
                        save(f"capsule-{side}-state.json", state)
                        shot(f"capsule-{side}.png")
                check(counter()["count"] == 0, "Preparing/dragging the capsule clicked the probe")
                tap(state["bounds"])
                state = wait(lambda s: s.get("expanded") and not s.get("transitioning") and s.get("startEnabled"),
                             "Icon controls did not become manually startable")
                toolbar(state)
                save(name + "-before.json", state)
                if trial == 1:
                    shot(name + "-toolbar.png")
                tap(state["startBounds"])
                end = time.monotonic() + 120
                result = None
                last_count = 0
                last_progress = time.monotonic()
                while time.monotonic() < end:
                    try:
                        result = counter()
                    except (json.JSONDecodeError, FileNotFoundError):
                        time.sleep(0.4)
                        continue
                    if result["count"] >= 40:
                        break
                    if result["count"] != last_count:
                        last_count = result["count"]
                        last_progress = time.monotonic()
                    elif time.monotonic() - last_progress > 3:
                        observed = command("state")
                        if observed.get("completed") == 40 and not observed.get("running") and not observed.get("inFlight"):
                            break
                        last_progress = time.monotonic()
                    time.sleep(0.4)
                check(result is not None and result["count"] == 40, f"Finite speed run missed/added taps: {result}")
                check(result["order"] == ["A"] * 40 and result["a"] == 40 and result["b"] == 0,
                      "A tap hit a different target or repeated out of order")
                times = result["times"]
                check(len(times) == 40 and all(b > a for a, b in zip(times, times[1:])),
                      "Counter event timestamps are missing or non-increasing")
                state = wait(lambda s: s.get("completed") == 40 and not s.get("running") and not s.get("inFlight"),
                             "Finite run did not settle without overlapping input")
                toolbar(state)
                time.sleep(0.8)
                check(counter()["count"] == 40, "Finite run resumed on its own")
                check(state.get("pid") == host_pid and state.get("profiles") == profiles_before,
                      "Speed run restarted the host or changed saved profiles")
                gaps = [b - a for a, b in zip(times, times[1:])]
                ordered = sorted(gaps)
                sample = {"backend": args.backend, "trial": trial, "intervalMs": interval,
                          "pressDurationMs": 1, "count": 40, "ratePerSecond": 39000 / (times[-1] - times[0]),
                          "meanGapMs": statistics.mean(gaps), "medianGapMs": statistics.median(gaps),
                          "p95GapMs": ordered[math.ceil(len(ordered) * 0.95) - 1], "minGapMs": min(gaps),
                          "maxGapMs": max(gaps), "counter": result}
                samples.append(sample)
                save(name + "-result.json", sample)
                save(name + "-after.json", state)
                print(f"{args.backend} {name}: {sample['ratePerSecond']:.2f} taps/s; "
                      f"mean={sample['meanGapMs']:.2f}ms median={sample['medianGapMs']:.2f}ms "
                      f"p95={sample['p95GapMs']}ms", flush=True)
        # A human-length Pause press must stop early, not be cancelled by repeated input
        # and then mistaken for the finite limit or a new Start on release.
        for trial in range(1, 4):
            command("close")
            command("prepare-speed")
            command("launch")
            check(command("acquire").get("token", 0) > 0, "Pause test launch was rejected")
            state = wait(folded, "Pause test capsule did not settle")
            tap(state["bounds"])
            state = wait(lambda s: s.get("expanded") and not s.get("transitioning") and s.get("startEnabled"),
                         "Pause test controls did not settle")
            check(counter()["count"] == 0, "Pause test clicked before Start")
            tap(state["startBounds"])
            state = wait(lambda s: s.get("running") and s.get("startEnabled") and s.get("completed", 0) > 0,
                         "Fastest run did not start before the human-length pause")
            before = state["completed"]
            x, y = center(state["startBounds"])
            adb("shell", "input", "swipe", round(x), round(y), round(x), round(y), 200)
            paused = wait(lambda s: not s.get("running") and not s.get("inFlight"),
                          "Human-length Pause did not release the input lock")
            stopped = counter()["count"]
            check(paused.get("completed", 40) < 40 and stopped < 40,
                  "Pause was missed; the run stopped only at its finite limit")
            time.sleep(0.8)
            check(counter()["count"] == stopped and not command("state").get("running"),
                  "Releasing Pause resumed clicking")
            save(f"human-pause-{trial}.json", {"beforeCompleted": before, "afterCompleted": paused["completed"],
                                              "counter": stopped, "holdMs": 200, "state": paused})
            if trial == 1:
                shot("human-pause.png")
        # The user's unlimited case must remain active beyond any finite fixture count.
        command("close")
        command("prepare-speed-unlimited")
        command("launch")
        check(command("acquire").get("token", 0) > 0, "Unlimited test launch was rejected")
        state = wait(folded, "Unlimited test capsule did not settle")
        tap(state["bounds"])
        state = wait(lambda s: s.get("expanded") and not s.get("transitioning") and s.get("startEnabled"),
                     "Unlimited test controls did not settle")
        check(state.get("clickCount") == 0 and state.get("pressDurationMs") == 1 and state.get("intervalMs") == 1,
              "Unlimited test did not use 1ms/1ms with count zero")
        tap(state["startBounds"])
        end = time.monotonic() + 60
        observed = None
        while time.monotonic() < end:
            try:
                observed = counter(16384)
            except (json.JSONDecodeError, FileNotFoundError):
                time.sleep(0.2)
                continue
            if observed["count"] >= 50:
                break
            time.sleep(0.2)
        check(observed is not None and observed["count"] >= 50 and observed["b"] == 0,
              "Unlimited run did not pass 50 real taps")
        state = command("state")
        check(state.get("running"), "Unlimited run stopped at a finite limit")
        tap(state["startBounds"])
        paused = wait(lambda s: not s.get("running") and not s.get("inFlight"), "Unlimited Pause did not settle")
        stopped = counter(16384)["count"]
        time.sleep(0.8)
        check(counter(16384)["count"] == stopped and not command("state").get("running"),
              "Unlimited run resumed after Pause")
        save("unlimited.json", {"countAtPause": stopped, "state": paused})
        fast = statistics.mean(s["meanGapMs"] for s in samples if s["intervalMs"] == 1)
        baseline = statistics.mean(s["meanGapMs"] for s in samples if s["intervalMs"] == 100)
        check(fast < baseline, f"Shortest setting was not faster in the measured comparison: {fast} vs {baseline}")
        save("summary.json", {"backend": args.backend, "assertions": assertions, "samples": samples,
                              "meanFastGapMs": fast, "meanBaselineGapMs": baseline,
                              "note": "One emulator's actual event times; not a device-independent frequency guarantee."})
        print(f"PASS ClickerSpeed {args.backend}: {assertions} assertions; finite ordered input; "
              f"no count display; saved profiles retained", flush=True)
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
