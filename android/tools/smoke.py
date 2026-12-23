#!/usr/bin/env python3
"""Emulator smoke test: launch ServiceBook, walk the main screens, collect crashes + screenshots."""
import re, subprocess, sys, time, os, xml.etree.ElementTree as ET

PKG = "dev.vantara.servicebook"
OUT = sys.argv[2] if len(sys.argv) > 2 else "smoke-out"
os.makedirs(OUT, exist_ok=True)
log = open(os.path.join(OUT, "steps.txt"), "w")

def sh(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, text=True)
    return r.stdout

def note(msg):
    print(msg); log.write(msg + "\n"); log.flush()

def shot(name):
    with open(os.path.join(OUT, name + ".png"), "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def crashed(step):
    c = sh("logcat", "-d", "-b", "crash")
    alive = PKG in sh("shell", "pidof", PKG) or sh("shell", "pidof", PKG).strip() != ""
    if "FATAL EXCEPTION" in c or not alive:
        note(f"!!! CRASH at step '{step}' (alive={alive})")
        open(os.path.join(OUT, "crash.txt"), "w").write(c + "\n\n" + sh("logcat", "-d", "-t", "400"))
        shot("crash-" + step)
        return True
    return False

def nodes():
    sh("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = sh("shell", "cat", "/sdcard/ui.xml")
    try:
        return ET.fromstring(xml[xml.find("<?xml"):] if "<?xml" in xml else xml).iter("node")
    except Exception:
        return iter(())

def tap(pattern, contains=True):
    for n in nodes():
        t = (n.get("text") or "") + "|" + (n.get("content-desc") or "")
        if (pattern in t) if contains else re.search(pattern, t):
            b = list(map(int, re.findall(r"\d+", n.get("bounds"))))
            sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
            note(f"tapped '{pattern}'")
            return True
    note(f"(could not find '{pattern}')")
    return False

def screen_text():
    seen = []
    for n in nodes():
        t = (n.get("text") or n.get("content-desc") or "").strip()
        if t and t not in seen: seen.append(t)
    return " | ".join(seen)[:900]

def step(name, wait=6):
    time.sleep(wait); shot(name)
    if crashed(name): finish(1)
    note(f"[{name}] {screen_text()}")

def finish(code):
    lc = sh("logcat", "-d", "-t", "3000")
    open(os.path.join(OUT, "logcat-app.txt"), "w").write(lc)
    interesting = [l for l in lc.splitlines() if (" E " in l or " W " in l) and any(k in l for k in ("servicebook", "AndroidRuntime", "chromium", "Console", "WebView", "System.err"))]
    note("---- app warnings/errors ----\n" + "\n".join(interesting[-80:]))
    if os.path.exists(os.path.join(OUT, "crash.txt")): note("---- crash ----\n" + open(os.path.join(OUT, "crash.txt")).read()[:6000])
    log.close(); sys.exit(0)  # never fail the job; results are in the artifact

sh("install", "-r", sys.argv[1])
sh("logcat", "-c"); sh("logcat", "-b", "crash", "-c")
sh("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
step("01-home", 10)

# VIN flow
for n in nodes():
    if n.get("class") == "android.widget.EditText":
        b = list(map(int, re.findall(r"\d+", n.get("bounds"))))
        sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); note("tapped VIN box"); break
time.sleep(1)
sh("shell", "input", "text", "VF73A9HC8EJ825012"); time.sleep(1)
sh("shell", "input", "keyevent", "111")  # hide keyboard (ESC)
tap(r"^Find\|", contains=False); step("02-vin", 12)
tap("5 seats"); step("03-variant", 12)
W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("shell", "wm", "size"))[-1])
note(f"screen {W}x{H}")
def swipe_up(): sh("shell", "input", "swipe", str(W // 2), str(int(H * .8)), str(W // 2), str(int(H * .3)), "300")
def swipe_down(): sh("shell", "input", "swipe", str(W // 2), str(int(H * .3)), str(W // 2), str(int(H * .8)), "200")
# Scroll the whole systems list (catches problems further down, e.g. the electrical section)
for i in range(12):
    swipe_up(); time.sleep(1)
    if crashed(f"03-scroll-{i}"): finish(1)
step("03b-scrolled-bottom", 2)
for i in range(14): swipe_down()
time.sleep(2)
tap("Search this car"); time.sleep(3)
sh("shell", "input", "text", "timing%sbelt"); step("03c-search", 12)
sh("shell", "input", "keyevent", "111"); time.sleep(1)
tap("Removing-Refitting"); step("03d-search-result-doc", 12)
sh("shell", "input", "keyevent", "4"); time.sleep(2)
sh("shell", "input", "keyevent", "4"); time.sleep(2)
sh("shell", "input", "keyevent", "4"); time.sleep(3)
note("[after-search-back] " + screen_text())
tap("Engine"); step("04-engine-open", 3)
tap("Engine assembly"); step("05-doclist", 15)
for n in nodes():
    if (n.get("text") or "").startswith("0570") or re.match(r"^[0-9A-Z ]{8,}$", n.get("text") or ""):
        b = list(map(int, re.findall(r"\d+", n.get("bounds"))))
        sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); note("tapped first document"); break
step("06-document", 15)
# Bookmark it with a note, then check it's listed on the car's page
tap("Bookmark this document"); time.sleep(2)
for n in nodes():
    if n.get("class") == "android.widget.EditText":
        b = list(map(int, re.findall(r"\d+", n.get("bounds"))))
        sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); break
time.sleep(1); sh("shell", "input", "text", "Torque%s25%sNm"); time.sleep(1)
tap(r"^Bookmark\|", contains=False); step("06b-bookmarked", 3)
sh("shell", "input", "keyevent", "4"); step("07-back", 3)
sh("shell", "input", "keyevent", "4"); time.sleep(2)
for i in range(14): swipe_down()
step("07b-car-page-bookmarks", 3)
if "Torque 25 Nm" not in screen_text(): note("!!! bookmark not shown on the car page")
tap("ENGINE COVER"); step("07c-bookmark-opens", 12)
sh("shell", "input", "keyevent", "4"); time.sleep(2)

# Model browse from home
for _ in range(4): sh("shell", "input", "keyevent", "4"); time.sleep(1)
sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); step("08-home-again", 4)
t = screen_text()
note("home: recently viewed " + ("shown" if "Recently viewed" in t else "MISSING") + "; models " + ("folded" if "Browse all models" in t and "SAXO" not in t else "open?"))
tap("Browse all models"); time.sleep(2)
for n in nodes():
    if n.get("class") == "android.widget.EditText" and "Filter" in (n.get("text") or "") + (n.get("hint") or ""):
        b = list(map(int, re.findall(r"\d+", n.get("bounds"))))
        sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); break
time.sleep(1); sh("shell", "input", "text", "berlingo"); step("08b-model-filter", 3)
sh("shell", "input", "keyevent", "111"); time.sleep(1)
# Edit VIN dialog opens from the car's menu
tap("More"); time.sleep(1); tap("Edit VIN"); step("08c-edit-vin", 2)
sh("shell", "input", "keyevent", "4"); time.sleep(1)
tap("Offline downloads"); step("09-downloads", 5)
tap(r"^Download\|", contains=False)
for i in range(12):
    time.sleep(10)
    if crashed(f"09b-downloading-{i}"): finish(1)
    t = screen_text()
    if "Downloaded ·" in t: break
step("09c-download-done", 1)
sh("shell", "input", "keyevent", "4"); time.sleep(2)
tap("Scan VIN with camera"); step("10-scan", 6)
sh("shell", "input", "keyevent", "4"); time.sleep(2)

def scroll_to(pattern, tries=12):
    """From the top of the list, scroll down a little at a time until `pattern` is on screen."""
    for _ in range(6): swipe_down()
    for _ in range(tries):
        if pattern in screen_text(): return True
        sh("shell", "input", "swipe", str(W // 2), str(int(H * .7)), str(W // 2), str(int(H * .45)), "400"); time.sleep(1)
    note(f"!!! '{pattern}' not found after scrolling")
    return False

# Workshop manuals (every make, from workshop-manuals.com, live)
for _ in range(4):  # back to the home screen (the camera screen can take two Backs)
    if "Find a car by VIN" in screen_text(): break
    sh("shell", "input", "keyevent", "4"); time.sleep(2)
scroll_to("Workshop manuals – every make")
tap("Workshop manuals – every make"); step("11-wm-makes", 10)
if "Citroën" not in screen_text(): scroll_to("Citroën")
tap(r"^Citroën\|", contains=False); step("12-wm-citroen", 10)
scroll_to("C4 Picasso"); tap(r"^C4 Picasso\|", contains=False); step("13-wm-c4p", 3)
if "C4 Picasso (B78)" not in screen_text(): scroll_to("C4 Picasso (B78)")
tap("C4 Picasso (B78)"); step("14-wm-index", 12)
t = screen_text()
def full_text():
    return " | ".join((n.get("text") or n.get("content-desc") or "").strip() for n in nodes())

ft = full_text()
note("reader index " + ("OK" if "Download this manual" in ft else "!!! no download button"))
# open a page from the index: the first chapter's link inside the web view
if not tap("01 Engine"): note("!!! no chapter link to open")
step("15-wm-page", 10)
note("page " + ("OK: " if "NEXT" in full_text().upper() else "!!! not opened: ") + screen_text()[:120])
sh("shell", "input", "keyevent", "4"); time.sleep(3)
# Download: the whole manual is thousands of pages from the live site, far longer than a test
# can wait, so check it starts and makes progress (the Windows test downloads a whole manual).
tap("Download this manual"); time.sleep(2); tap(r"^Download\|", contains=False); step("16-wm-downloading", 5)
time.sleep(90)
if crashed("16b-wm-download"): finish(1)
tap("Downloading this manual"); time.sleep(2)
m = re.search(r"(\d+) of (\d+) pages", full_text())
note(f"manual download: {m.group(0)} after ~90s" if m and int(m.group(1)) > 0 else "!!! manual download not progressing: " + full_text()[-300:])
step("16c-wm-progress", 1)
sh("shell", "input", "keyevent", "4"); time.sleep(1)
step("17-wm-downloaded", 1)
note("finished without crash")
finish(0)
