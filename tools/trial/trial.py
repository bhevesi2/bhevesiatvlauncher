#!/usr/bin/env python3
"""The trial of a version before it is released: on a virtual TV with 2 GB of memory every page of
the launcher is opened and walked through with the remote's buttons. It fails when the launcher
stops or hangs, when it holds too much memory, or when the button service is gone.

    trial.py launcher.apk out/      (a virtual TV runs, and nas.sh's share is there)
"""
import base64, json, os, random, re, subprocess, sys, tempfile, threading, time

PKG = "hu.otthon.launcher"
KEYS = PKG + "/" + PKG + ".KeyService"
NAS = "/srv/trial"
# the medium tier's budget (core/Memory.kt): what the launcher may hold by itself
OWN_MB = 400
# the whole program as Android counts it, its graphics too
PSS_MB = 480

UP, DOWN, LEFT, RIGHT, OK, BACK, HOME = 19, 20, 21, 22, 23, 4, 3
ARROWS = [DOWN] * 5 + [RIGHT] * 5 + [LEFT] * 2 + [UP] * 2
# only where OK opens nothing of another app and changes no setting
WITH_OK = ARROWS + [OK, BACK]

PAGES = [  # page, buttons, how many
    ("HomeActivity", ARROWS, 50),
    ("GamesActivity", ARROWS, 40),
    ("MediaActivity", ARROWS, 50),
    ("MusicActivity", ARROWS, 20),
    ("MaActivity", ARROWS, 30),
    ("TodayActivity", ARROWS, 20),
    ("PhotosActivity", ARROWS, 20),
    ("CamerasActivity", ARROWS, 15),
    ("DashboardActivity", ARROWS, 20),
    ("LovelaceActivity", ARROWS, 15),
    ("FilesActivity", WITH_OK, 30),
    ("ControllersActivity", ARROWS, 15),
    ("AllAppsActivity", ARROWS, 30),
    ("SettingsActivity", ARROWS, 70),
]

out = sys.argv[2]
os.makedirs(out, exist_ok=True)
faults, rows = [], []


ADB = os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb") if os.environ.get("ANDROID_HOME") else "adb"


def adb(*a, timeout=60, binary=False):
    r = subprocess.run([ADB, *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode(errors="replace").strip()


def sh(cmd, timeout=60):
    return adb("shell", cmd, timeout=timeout)


def fault(where, what):
    faults.append(f"{where}: {what}")
    print("FAULT", faults[-1], flush=True)


def pid(part=""):
    return sh(f"pidof {PKG}{part}").split(" ")[0]


def wait(what, seconds):
    end = time.time() + seconds
    while time.time() < end:
        if what():
            return True
        time.sleep(0.5)
    return False


class Log(threading.Thread):
    """The TV's whole log, from the start to the end of the trial."""
    # the launcher's own only: the virtual TV's other programs have faults too
    BAD = re.compile(r"(Process: |Fatal signal.*|ANR in |am_anr.*|am_crash.*|lowmemorykiller.*)[\w.]*otthon")

    def __init__(self):
        super().__init__(daemon=True)
        self.bad, self.own, self.last = [], 0, 0
        self.file = open(f"{out}/logcat.txt", "w")
        self.p = subprocess.Popen([ADB, "logcat", "-b", "main,system,crash,events", "-v", "threadtime"],
                                  stdout=subprocess.PIPE, text=True, errors="replace")

    def run(self):
        for l in self.p.stdout:
            self.file.write(l)
            if self.BAD.search(l):
                self.bad.append(l.strip()[:300])
            m = re.search(r"OtthonMem.*own (\d+) MB", l)
            if m:
                self.last = int(m[1])
                self.own = max(self.own, self.last)

    def take(self):
        bad, own = self.bad, self.own
        self.bad = []
        # told once a minute while nothing changes: the last one stands until then
        self.own = self.last
        return bad, own


def pss():
    m = re.search(r"TOTAL\s+(\d+)", sh(f"dumpsys meminfo {PKG}", timeout=90))
    return int(m[1]) // 1024 if m else 0


def put(name, text, uid):
    """A file into the launcher's own folder, owned by it."""
    with tempfile.NamedTemporaryFile("w", delete=False) as f:
        f.write(text)
    adb("push", f.name, "/data/local/tmp/put")
    d = f"/data/data/{PKG}/files"
    sh(f"mkdir -p {d} && cp /data/local/tmp/put {d}/{name} && chown -R {uid}:{uid} {d} && chmod 600 {d}/{name} && restorecon -R {d}")


def set_up(apk):
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    print("free:", sh("grep -E 'MemTotal|MemAvail' /proc/meminfo"), flush=True)
    done = adb("install", "-r", "-g", apk, timeout=300)
    if "Success" not in done:
        sys.exit("the launcher could not be installed: " + done)
    uid = re.search(r"userId=(\d+)", sh(f"dumpsys package {PKG}"))[1]
    put("media_sources.json", json.dumps([{"id": "trial", "name": "Filmek", "kind": "smb", "host": "10.0.2.2",
                                           "share": "TV", "path": "Filmek", "user": os.environ.get("USER", "runner")}]), uid)
    put("secrets.json", json.dumps({"media_pw_trial": "trial"}), uid)
    # the first setup counts as done: until then Android swallows the Home button
    sh("settings put global device_provisioned 1; settings put secure user_setup_complete 1; settings put secure tv_user_setup_complete 1")
    sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
    # the TV's own home screen steps back, or Home would open that one
    sh("pm disable-user --user 0 com.google.android.tvlauncher; pm disable-user --user 0 com.google.android.leanbacklauncher")
    print("home:", sh(f"cmd package set-home-activity {PKG}/.HomeActivity"), flush=True)
    sh(f"settings put secure enabled_accessibility_services {KEYS}; settings put secure accessibility_enabled 1")


def check(where, main, keys):
    """After a page: everything still runs, as the same processes."""
    time.sleep(1)
    bad, own = log.take()
    for b in dict.fromkeys(bad):
        fault(where, b)
    now = (pid(), pid(":keys"))
    if now[0] != main:
        fault(where, f"the launcher stopped (process {main} is now {now[0] or 'gone'})")
    if now[1] != keys:
        fault(where, f"the button service stopped (process {keys} is now {now[1] or 'gone'})")
    size = pss()
    if own > OWN_MB:
        fault(where, f"the launcher took {own} MB by itself, more than {OWN_MB}")
    if size > PSS_MB:
        fault(where, f"the launcher holds {size} MB, more than {PSS_MB}")
    rows.append((where, own, size))
    print(f"{where}: own up to {own} MB, whole {size} MB", flush=True)
    return now


def press(codes):
    # a few at a time, as fast as a hand on the remote
    for i in range(0, len(codes), 5):
        sh(";".join(f"input keyevent {c}" for c in codes[i:i + 5]))


def home():
    """The launcher's home screen is in front."""
    return "launcher.HomeActivity" in front()


def front():
    return sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")


def shot(name):
    png = adb("exec-out", "screencap", "-p", binary=True)
    with open(f"{out}/{name}.png", "wb") as f:
        f.write(png)


def boxes():
    d = f"{NAS}/.meta/logs"
    return {f for f in os.listdir(d) if f.startswith("blackbox-")} if os.path.isdir(d) else set()


def walk():
    hand = random.Random(1)
    sh(f"am start -W -n {PKG}/.HomeActivity")
    if not wait(lambda: pid() and pid(":keys"), 40):
        fault("start", f"not running after 40 s: launcher {pid() or 'no'}, button service {pid(':keys') or 'no'}")
    time.sleep(15)
    shot("00-start")
    now = check("start", pid(), pid(":keys"))
    for n, (page, buttons, count) in enumerate(PAGES, 1):
        sh(f"am start -n {PKG}/.{page}")
        time.sleep(4)
        top = sh("dumpsys window | grep mCurrentFocus")
        if PKG not in top:
            fault(page, "did not come to the front: " + top)
        if page == "GamesActivity":
            # the covers are looked up; then More, where build 264 stopped
            time.sleep(25)
            press([UP, UP, UP, RIGHT, RIGHT, OK])
            time.sleep(2)
            shot(f"{n:02}-{page}-more")
            press([BACK])
        press([hand.choice(buttons) for _ in range(count)])
        time.sleep(1)
        shot(f"{n:02}-{page}")
        now = check(page, *now)
    press([HOME])
    if not wait(home, 15):
        fault("home button", "the home screen did not come back, in front: " + front())
    # fast, through everything, as after a fault nobody believes in
    for page, _, _ in PAGES:
        sh(f"am start -n {PKG}/.{page}")
        press([DOWN, RIGHT])
    press([HOME])
    time.sleep(8)
    return check("all pages quickly", *now)


def rescue():
    """What should help in trouble does: the button service comes back, and the fault's log is on the Network Storage."""
    before = boxes()
    keys = pid(":keys")
    sh(f"kill -9 {keys}")
    began = time.time()
    bound = lambda: pid(":keys") not in ("", keys) and "app=ProcessRecord" in sh("dumpsys activity services KeyService")
    if wait(bound, 30):
        print(f"the button service came back in {time.time() - began:.0f} s", flush=True)
    else:
        fault("button service ended", "it did not come back in 30 s")
    # as on the Sony: the process ends in native code, while the home screen is in front
    main = pid()
    sh(f"kill -6 {main}")
    began = time.time()
    if wait(lambda: pid() not in ("", main) and home(), 40):
        print(f"the launcher came back in {time.time() - began:.0f} s", flush=True)
    else:
        fault("launcher crashed", "it did not come back in 40 s, in front: " + front())
    if not wait(lambda: any("crash" in b for b in boxes() - before), 60):
        fault("black box", f"the crash is not on the Network Storage, only {sorted(boxes() - before)}")
    for b in boxes():
        with open(f"{NAS}/.meta/logs/{b}", "rb") as f, open(f"{out}/{b}", "wb") as t:
            t.write(f.read())
    print("black boxes:", *sorted(boxes()), sep="\n  ", flush=True)


set_up(sys.argv[1])
log = Log()
log.start()
try:
    walk()
    # asked for by the launcher itself during the walk: stalls, memory
    for b in sorted(boxes()):
        fault("black box", f"the launcher wrote down a fault: {b}")
    rescue()
except Exception as e:
    fault("trial", repr(e))
finally:
    log.p.terminate()

table = ["### Trial on a 2 GB, Android 9 virtual TV", "", "| Page | Own, at most (MB) | Whole (MB) |", "|---|---|---|"]
table += [f"| {a} | {b or '–'} | {c} |" for a, b, c in rows]
table += ["", "**Passed**" if not faults else "**Failed**\n\n" + "\n".join("- " + f.replace("|", "/") for f in faults)]
with open(os.environ.get("GITHUB_STEP_SUMMARY", f"{out}/summary.md"), "a") as f:
    f.write("\n".join(table) + "\n")
print("\n".join(table))


def tell():
    """Into the job's log too: what went on around a fault, and all the screens small on one sheet."""
    if faults:
        print("::group::The launcher's lines around the faults")
        with open(f"{out}/logcat.txt", errors="replace") as f:
            lines = f.read().splitlines()
        near = set()
        for i, l in enumerate(lines):
            if Log.BAD.search(l):
                near.update(range(max(0, i - 15), min(len(lines), i + 45)))
            elif re.search(r"Otthon(Mem|Box|Crash|Keys|Nas)", l):
                near.add(i)
        print("\n".join(lines[i][:260] for i in sorted(near)[:900]))
        print("::endgroup::")
    print("::group::Screens (a JPEG in base64)")
    subprocess.run(f"ffmpeg -loglevel error -y -pattern_type glob -i '{out}/*.png' -vf scale=480:-1,tile=4x5:padding=6 -frames:v 1 -q:v 6 {out}/sheet.jpg", shell=True)
    if os.path.exists(f"{out}/sheet.jpg"):
        with open(f"{out}/sheet.jpg", "rb") as f:
            text = base64.b64encode(f.read()).decode()
        for i in range(0, len(text), 4000):
            print("SHEET " + text[i:i + 4000])
    print("::endgroup::")


tell()
sys.exit(1 if faults else 0)
