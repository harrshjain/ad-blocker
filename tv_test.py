#!/usr/bin/env python3
"""Find out whether the app playing on the TV can be sped up from outside.

    python3 tv_test.py TV_ADDRESS movie    while the movie or show itself is playing
    python3 tv_test.py TV_ADDRESS ad       as soon as an ad starts

It asks the app for 8x speed for up to 3 seconds, then goes back to normal and times the picture to
make sure. During an ad, if the app refuses, it also asks for a 10 second jump. Nothing is installed
on the TV: a small helper is copied there, given notification access so it can see playback controls,
and removed afterwards.

Needs adb on this computer, and ADB or USB debugging turned on in the TV's developer options.
"""

import argparse
import json
import re
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path
from xml.etree import ElementTree

HERE = Path(__file__).resolve().parent
HELPER = HERE / "tv_helper" / "tv-test.jar"
RESULTS = HERE / "tv-results.jsonl"
HELPER_ON_TV = "/data/local/tmp/tv-test.jar"
HELPER_NAME = "com.android.shell/TvTest"
SCREEN_ON_TV = "/data/local/tmp/tv-test.xml"

NAMES = {
    "in.startv.hotstar": "JioHotstar",
    "com.amazon.amazonvideo.livingroom": "Prime Video",
    "com.google.android.youtube.tv": "YouTube",
}
STILL_FAST = "If the picture is still racing, press Back on the remote and open the video again."
# What an app says other apps may do to it (android.media.session.PlaybackState)
ACTIONS = {
    1: "stop", 2: "pause", 4: "play", 8: "rewind", 16: "previous", 32: "next",
    64: "fast forward", 256: "seek", 512: "play/pause", 4194304: "speed",
}


def adb(*args, timeout=30):
    done = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    return done.stdout + done.stderr


def connect(tv):
    """Connect to the TV. The first time, someone has to allow this computer on its screen."""
    asked = False
    deadline = time.time() + 60
    while time.time() < deadline:
        said = adb("connect", tv).strip()
        state = adb("-s", tv, "get-state").strip()
        if state == "device":
            return
        if "refused" in said:
            sys.exit("The TV refused the connection. Turn on ADB or USB debugging in its developer options.")
        if "offline" in state:  # an old connection from before the TV went to sleep
            adb("disconnect", tv)
        elif "authenticat" in said or "unauthorized" in state:
            if not asked:
                print("The TV is asking about this computer. Tick 'Always allow' and confirm. I'll wait for a minute.")
            asked = True
        elif "connected to" not in said:
            sys.exit(f"Can't reach the TV: {said}")
        time.sleep(2)
    sys.exit("The TV still hasn't allowed this computer. Look for a debugging prompt on its screen, then try again.")


def look(tv):
    """Return the app on the screen, and whether the app that is playing knows its position."""
    seen = adb("-s", tv, "shell", "dumpsys activity activities | grep ResumedActivity; "
                                  "dumpsys media_session | grep state=PlaybackState")
    app = re.search(r"ResumedActivity.* u\d+ ([\w.]+)/", seen)
    if not app:
        sys.exit(f"Can't tell which app is on the TV's screen:\n{seen}")
    return app[1], not re.search(r"\b3\)?, position=-1,", seen)


def run_helper(tv, app, speed, jump):
    """Run the helper on the TV while reading the text on its screen. Returns (events, text)."""
    adb("-s", tv, "push", str(HELPER), HELPER_ON_TV)
    screen = subprocess.Popen(
        ["adb", "-s", tv, "shell",
         f"uiautomator dump {SCREEN_ON_TV} >/dev/null 2>&1; cat {SCREEN_ON_TV}; rm -f {SCREEN_ON_TV}"],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
    # The trap keeps this going if the connection drops, so normal speed and access are still restored.
    output = adb("-s", tv, "shell",
                 f"trap '' HUP; cmd notification allow_listener {HELPER_NAME}; "
                 f"CLASSPATH={HELPER_ON_TV} app_process / TvTest {speed} {app} {'jump' if jump else ''}; "
                 f"cmd notification disallow_listener {HELPER_NAME}; rm -f {HELPER_ON_TV}", timeout=60)
    try:
        xml = screen.communicate(timeout=15)[0]
    except subprocess.TimeoutExpired:
        screen.kill()
        xml = ""

    events, said = [], []
    for line in output.splitlines():
        try:
            events.append(dict(json.loads(line)))
        except (ValueError, TypeError):  # an error message, or a line cut off by a dropped connection
            said.append(line)
    if not events or events[-1]["event"] != "done":
        problem = "\n".join(line for line in said if not line.startswith("{"))
        sys.exit(f"The test stopped early. {problem or 'The connection to the TV probably dropped.'}")
    return events, visible_text(xml)


def visible_text(xml):
    """List the text on the screen, in case our own app has to spot ads by it."""
    try:
        nodes = ElementTree.fromstring(xml).iter("node")
    except ElementTree.ParseError:  # empty, because the screen kept changing or shows no text
        return []
    found = (node.get(kind) for node in nodes for kind in ("text", "content-desc"))
    return list(dict.fromkeys(filter(None, found)))


def app_version(tv, app):
    found = re.search(r"versionName=(\S+)", adb("-s", tv, "shell", f"dumpsys package {app} | grep versionName"))
    return found[1] if found else None


def chosen_session(events):
    return next((e for e in events if e["event"] == "session" and e["chosen"]), None)


def speeds(events, normal):
    """Return the top speed the app reported, and the real one worked out from its positions."""
    updates = [e for e in events if e["event"] == "update" and "speed" in e]
    fast = [e for e in updates if e["speed"] > normal + 0.05]
    if not fast:
        return None, None
    top, start = max(e["speed"] for e in fast), fast[0]
    end = next((e for e in updates[updates.index(start):] if e not in fast), None)
    if not end or end["updated"] <= start["updated"]:
        return top, None
    real = (end["position"] - start["position"]) / (end["updated"] - start["updated"])
    # Anything else means the ad ended in between, so the two positions don't belong together.
    return top, real if 0 < real < 1.5 * top else None


def jumped(events):
    """Did the app land somewhere it wouldn't have reached by playing on? None if it wasn't asked."""
    asked = next((e for e in events if e["event"] == "send" and "jump" in e), None)
    if not asked:
        return None
    for event in events[events.index(asked):]:
        if event["event"] == "update" and event.get("position", -1) >= 0:
            expected = asked["position"] + event["updated"] - asked["at"]
            if not -3000 < event["position"] - expected < 1500:  # a pause to load can explain -2000
                return True
    return False


def verdict(events, app, playing):
    """Put the result in one sentence."""
    name = NAMES.get(app, app)
    session = chosen_session(events)
    if not session:
        if any(e["event"] == "session" and e["app"] == app for e in events):
            return f"{name} isn't playing. Press play and run this again."
        return f"{name} has no playback controls that other apps can reach."
    if any(e["event"] == "too_late" for e in events):
        return f"This {playing} is almost over, so I left it alone. Run this again when the next one starts."
    top, real = speeds(events, session["speed"] or 1)
    if top:
        after = next((e["measured"] for e in events if e["event"] == "normal"), 0)
        return (f"{name} sped up to {top:g}x during the {playing}" + (f" (measured {real:.1f}x).\n" if real else ".\n")
                + ("It's back at normal speed, which I timed." if abs(after - 1) < 0.15 else
                   "I couldn't confirm that it's back at normal speed. " + STILL_FAST))
    jump = {None: "", True: " It did jump ahead.", False: " It ignored the jump too."}[jumped(events)]
    return (f"{name} ignored the speed-up during the {playing}.{jump}\n"
            f"If you saw the picture race anyway, it worked: some apps don't report their speed. {STILL_FAST}")


def main():
    parser = argparse.ArgumentParser(description="Check whether the app playing on the TV can be sped up.")
    parser.add_argument("tv", metavar="TV_ADDRESS", help="the TV's name or IP address, on Tailscale or your Wi-Fi")
    parser.add_argument("playing", choices=["movie", "ad"], help="what is on the screen right now")
    parser.add_argument("--speed", type=float, default=8, help="speed to ask for (default: %(default)g)")
    args = parser.parse_args()
    tv = args.tv if ":" in args.tv else args.tv + ":5555"

    try:
        connect(tv)
        app, position_known = look(tv)
        # Without a real position, a jump could send the movie back to the start.
        events, text = run_helper(tv, app, args.speed, args.playing == "ad" and position_known)
        version = app_version(tv, app)
    except FileNotFoundError:
        sys.exit("adb isn't installed. On a Mac: brew install --cask android-platform-tools")
    except subprocess.TimeoutExpired:
        sys.exit("The TV stopped answering. Check that it's on, then try again.")
    except KeyboardInterrupt:
        sys.exit("Stopped. The TV goes back to normal by itself in a few seconds.")

    info = events[0]
    chosen = chosen_session(events)
    result = verdict(events, app, args.playing)
    print(f"TV: {info['brand']} {info['model']}, Android {info['android']}")
    if chosen:
        allowed = [name for bit, name in ACTIONS.items() if chosen.get("actions", 0) & bit]
        print(f"{NAMES.get(app, app)} {version} allows: {', '.join(allowed) or 'nothing'}")
    print(result)

    record = {"time": datetime.now().isoformat(timespec="seconds"), "playing": args.playing, "app": app,
              "version": version, "asked_speed": args.speed, "result": result, "screen_text": text,
              "events": [e for e in events if e.get("app", app) == app]}
    # In stream links, the part after "?" holds the account's id and access key, so it isn't saved.
    line = re.sub(r'(https?://[^"?\s]+)\?[^"\s]*', r"\1", json.dumps(record, ensure_ascii=False))
    with RESULTS.open("a", encoding="utf-8") as file:
        file.write(line + "\n")
    print(f"Details saved in {RESULTS.name}")


if __name__ == "__main__":
    main()
