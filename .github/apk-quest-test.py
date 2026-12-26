"""Essai de BOBvr Quest dans un émulateur Android (lancé par apk-quest.yml).

8 faux capteurs et un faux VRChat : l'OSC doit être allumé au premier
lancement, les pieds doivent bouger chez VRChat quand la jambe bouge, et ça doit
continuer quand l'app passe en arrière-plan.
"""

import json
import math
import os
import re
import socket
import struct
import subprocess
import sys
import threading
import time
import urllib.request

import websocket

APP = "dev.slimevr.bobvr.android"
DATA = f"/data/data/{APP}/files"
OUT = "sortie"
# TrackerPosition : torse, bassin, cuisses, tibias, pieds
PARTS = [4, 6, 7, 8, 9, 10, 11, 12]
LEFT_THIGH = 7
MACS = [f"02:00:00:00:00:{i:02X}" for i in range(len(PARTS))]


def adb(*args, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    if check and r.returncode:
        sys.exit(f"adb {args} : {r.stderr.decode()} {r.stdout.decode()}")
    return r.stdout


def shell(cmd, check=True):
    return adb("shell", cmd, check=check).decode(errors="replace")


def check(ok, what):
    line = ("OK    " if ok else "ÉCHEC ") + what
    print(line, flush=True)
    with open(f"{OUT}/resultat.txt", "a") as f:
        f.write(line + "\n")
    failures.extend([] if ok else [what])


def screenshot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p"))


def server_log():
    return shell(f"cat {DATA}/slimevr-server_*.log", check=False)


def start():
    shell(f"am start -W -n {APP}/dev.slimevr.android.MainActivity")


def wait(what, condition, seconds=90):
    end = time.time() + seconds
    while time.time() < end:
        try:
            if condition():
                return check(True, what)
        except (Exception, SystemExit) as e:
            print(f"{what} : {e}", flush=True)
        time.sleep(2)
    check(False, what)


class Tracker:
    """Capteur SlimeVR : poignée de main, position sur le corps, rotation 50 fois/s."""

    def __init__(self, i):
        self.i, self.n, self.angle = i, 0, 0.0
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.connect(("127.0.0.1", 6969))

    def send(self, kind, data):
        self.n += 1
        try:
            self.sock.send(struct.pack(">IQ", kind, self.n) + data)
        except ConnectionRefusedError:
            pass

    def hello(self):
        fw = b"0.7.3"
        mac = bytes.fromhex(MACS[self.i].replace(":", ""))
        self.n = 0
        self.send(3, struct.pack(">IIIIIII", 4, 13, 1, 0, 0, 0, 22) + bytes([len(fw)]) + fw + mac)
        self.send(15, struct.pack(">BBBHBBB", 0, 1, 13, 0, 1, PARTS[self.i], 0))

    def rotation(self):
        s, c = math.sin(self.angle / 2), math.cos(self.angle / 2)
        self.send(17, struct.pack(">BBffffB", 0, 1, s, 0, 0, c, 0))


def osc(address, *floats):
    def pad(b):
        return b + b"\0" * (4 - len(b) % 4)

    return pad(address.encode()) + pad(b"," + b"f" * len(floats)) + struct.pack(f">{len(floats)}f", *floats)


def run_trackers():
    vrchat = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    while True:
        for t in trackers:
            t.rotation()
        # VRChat donne la position du casque
        vrchat.sendto(osc("/tracking/vrsystem/head/pose", 0, 1.6, 0, 0, 0, 0), ("127.0.0.1", 9001))
        time.sleep(0.02)


def listen(seconds=6):
    """Joue VRChat : écoute le port 9000 et rend la dernière position de chaque capteur."""
    shell("rm -f /data/local/tmp/osc.bin")
    shell(f"timeout {seconds} nc -u -l -p 9000 > /data/local/tmp/osc.bin", check=False)
    raw = adb("exec-out", "cat", "/data/local/tmp/osc.bin")
    found = {}
    for m in re.finditer(rb"/tracking/trackers/(\w+)/position\0+,fff\0{4}", raw):
        if m.end() + 12 <= len(raw):
            found[m[1].decode()] = struct.unpack(">3f", raw[m.end() : m.end() + 12])
    return found, raw.count(b"#bundle\0") / seconds


def page(js):
    pid = shell(f"pidof {APP}").strip()
    adb("forward", "tcp:9222", f"localabstract:webview_devtools_remote_{pid}")
    target = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json", timeout=10))[0]
    ws = websocket.create_connection(target["webSocketDebuggerUrl"], suppress_origin=True, timeout=20)
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": js, "returnByValue": True}}))
    answer = json.loads(ws.recv())
    ws.close()
    return answer["result"]["result"].get("value")


def go(path, name):
    """Clique sur un lien de l'interface."""
    found = page(f"""!!document.querySelector('a[href="{path}"]') && (document.querySelector('a[href="{path}"]').click(), true)""")
    check(found, f"lien {path} présent")
    time.sleep(5)
    screenshot(name)


def accept_trackers():
    """Comme au premier branchement : l'app demande d'accepter chaque nouveau capteur."""
    log = server_log()
    waiting = [t for t in trackers if f"Added sensor 0 for udp://{MACS[t.i]}" not in log]
    if waiting:
        waiting[0].hello()
        time.sleep(0.5)
        page("[...document.querySelectorAll('button')].find((b) => /^(Sure!|Oui!)$/.test(b.innerText.trim()))?.click()")
        waiting[0].hello()
    return not waiting


failures = []
os.makedirs(OUT, exist_ok=True)
adb("root")
adb("wait-for-device")
adb("install", sys.argv[1])
shell("wm size 1280x800; wm density 160")  # comme une fenêtre du Quest

# Premier lancement, sans aucun réglage
start()
wait("OSC vers VRChat allumé au premier lancement", lambda: "Sending to port 9000 at address 127.0.0.1" in server_log())
wait("API des plugins démarrée", lambda: "Plugin API started" in server_log(), 30)
wait("interface affichée", lambda: len(page("document.body.innerText") or "") > 20, 60)
time.sleep(5)
screenshot("1-premier-lancement")

adb("emu", "redir", "add", "udp:6969:6969")
adb("emu", "redir", "add", "udp:9001:9001")
trackers = [Tracker(i) for i in range(len(PARTS))]
wait("8 nouveaux capteurs acceptés dans l'app", accept_trackers, 120)

# Deuxième lancement : tout doit être gardé
page("""localStorage.setItem('config.json', JSON.stringify({
  ...JSON.parse(localStorage.getItem('config.json') ?? '{}'), doneOnboarding: true, lang: 'fr' })); 1""")
time.sleep(3)
shell(f"am force-stop {APP}")
shell(f"rm {DATA}/slimevr-server_*.log")
start()
wait("OSC toujours allumé au deuxième lancement", lambda: "Sending to port 9000 at address 127.0.0.1" in server_log())
time.sleep(15)
for t in trackers:
    t.hello()
threading.Thread(target=run_trackers, daemon=True).start()
wait("8 capteurs reconnus sans rien redemander", lambda: server_log().count("Added sensor 0") >= len(PARTS), 30)
time.sleep(5)
trackers[0].send(21, bytes([2]))  # réinitialisation complète
time.sleep(8)

before, rate = listen()
print(before, rate)
check({"1", "2", "3", "head"} <= before.keys(), "VRChat reçoit la tête, le bassin et les deux pieds")
check(rate > 30, f"assez de messages par seconde ({rate:.0f})")
screenshot("2-capteurs")

trackers[PARTS.index(LEFT_THIGH)].angle = math.radians(45)
time.sleep(3)
after, _ = listen()
print(after)
moved = {k: math.dist(before[k], after[k]) for k in before.keys() & after.keys()}
check(moved.get("2", 0) > 0.1 and moved.get("3", 1) < 0.1, f"lever la jambe gauche bouge le pied gauche seulement ({moved})")

check(not page("""!!document.querySelector('a[href="/plugins"]')"""), "pas de bouton Plugins")
go("/settings/trackers", "3-reglages")
go("/settings/osc/vrchat", "4-reglages-osc")
check("9000" in page("[...document.querySelectorAll('input')].map((i) => i.value).join(' ')"), "page OSC VRChat ouverte")
go("/", "5-accueil")

# Une autre app devant (VRChat), l'app en arrière-plan
shell("am start -a android.settings.SETTINGS")
time.sleep(90)
_, rate = listen()
check(rate > 30, f"continue en arrière-plan ({rate:.0f} messages/s après 1 min 30)")
check("Tracker timed out" not in server_log(), "aucun capteur perdu")

with open(f"{OUT}/serveur.log", "w") as f:
    f.write(server_log())
with open(f"{OUT}/logcat.txt", "wb") as f:
    f.write(adb("logcat", "-d", "-t", "4000"))
sys.exit(1 if failures else 0)
