"""Essai complet de BOBvr Quest dans un émulateur Android (lancé par apk-quest.yml).

8 faux capteurs et un faux VRChat. Tout passe par la vraie interface : premier
lancement, réglages, calibrations, mouvements de chaque partie du corps, modes,
toutes les pages, coupures, arrière-plan.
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
# Faux capteurs : numéro TrackerPosition du serveur
PARTS = {
    "torse": 4, "bassin": 6, "cuisse G": 7, "cuisse D": 8,
    "tibia G": 9, "tibia D": 10, "pied G": 11, "pied D": 12,
}
# Numéros envoyés à VRChat (VRCOSCHandler)
VRC = {"bassin": "1", "pied G": "2", "pied D": "3", "genou G": "4", "genou D": "5", "torse": "6"}
MACS = {part: f"02:00:00:00:00:{i:02X}" for i, part in enumerate(PARTS)}
PAGES = [
    "/", "/checklist", "/vr-mode", "/vrc-warnings", "/firmware-update", "/plugins",
    "/settings/trackers", "/settings/dance", "/settings/osc/router", "/settings/osc/vrchat",
    "/settings/osc/vmc", "/settings/interface", "/settings/interface/home", "/settings/advanced",
    "/settings/serial", "/settings/firmware-tool",
    "/onboarding/home", "/onboarding/error-collecting-consent", "/onboarding/wifi-creds",
    "/onboarding/quiz/slime-set", "/onboarding/quiz/usage", "/onboarding/quiz/runtime",
    "/onboarding/quiz/mocap-pos", "/onboarding/dongle", "/onboarding/connect-trackers",
    "/onboarding/trackers-assign", "/onboarding/mounting/choose", "/onboarding/mounting/auto",
    "/onboarding/mounting/manual", "/onboarding/body-proportions/auto",
    "/onboarding/body-proportions/manual", "/onboarding/body-proportions/scaled",
    "/onboarding/stay-aligned",
]
failures = []


# --- Le casque (émulateur) ---


def adb(*args, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    if check and r.returncode:
        raise RuntimeError(f"adb {args} : {r.stderr.decode()} {r.stdout.decode()}")
    return r.stdout


def shell(cmd, check=True):
    return adb("shell", cmd, check=check).decode(errors="replace")


def install():
    adb("root")
    adb("wait-for-device")
    adb("install", sys.argv[1])
    shell("wm size 1280x800; wm density 160")  # comme une fenêtre du Quest


def start():
    shell(f"am start -W -n {APP}/dev.slimevr.android.MainActivity")


def stop():
    shell(f"am force-stop {APP}; rm -f {DATA}/slimevr-server_*.log")


def server_log():
    return shell(f"cat {DATA}/slimevr-server_*.log", check=False)


def server_config():
    return shell(f"cat {DATA}/vrconfig.yml", check=False)


def screenshot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p"))


def page(js):
    """Exécute du JavaScript dans l'interface et rend le résultat."""
    pid = shell(f"pidof {APP}").strip()
    adb("forward", "tcp:9222", f"localabstract:webview_devtools_remote_{pid}")
    target = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json", timeout=10))[0]
    ws = websocket.create_connection(target["webSocketDebuggerUrl"], suppress_origin=True, timeout=30)
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": js, "returnByValue": True}}))
    answer = json.loads(ws.recv())["result"]
    ws.close()
    if "exceptionDetails" in answer:
        raise RuntimeError(f"{js} : {answer['exceptionDetails']}")
    return answer["result"].get("value")


def vrchat_receives(seconds):
    """Joue VRChat dans le casque : tout ce qui arrive sur le port 9000."""
    shell("rm -f /data/local/tmp/osc.bin")
    shell(f"timeout {seconds} nc -u -l -p 9000 > /data/local/tmp/osc.bin", check=False)
    return adb("exec-out", "cat", "/data/local/tmp/osc.bin")


class ToHeadset:
    """Envoie en UDP depuis l'intérieur du casque. La redirection de port de
    l'émulateur se bloque dès que l'app cherche des capteurs en diffusion."""

    def __init__(self, port):
        self.cmd = ["adb", "shell", "-T", f"nc -u 127.0.0.1 {port}"]
        self.nc = None

    def send(self, data):
        if self.nc is None or self.nc.poll() is not None:
            self.nc = subprocess.Popen(self.cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, bufsize=0)
            time.sleep(0.5)
        try:
            self.nc.stdin.write(data)
        except BrokenPipeError:
            pass


def crashes():
    """Plantages et blocages de l'app notés par Android (garde aussi son journal)."""
    log = adb("logcat", "-d").decode(errors="replace").splitlines()
    with open(f"{OUT}/logcat.txt", "w") as f:
        f.writelines(line + "\n" for line in log[-6000:])
    found = [i for i, line in enumerate(log) if re.search(rf"FATAL EXCEPTION|ANR in {APP}|Fatal signal|System.err: (?!.*\[(INFO|WARNING|SEVERE)\]).*(Exception|Error)", line)]
    return [line for i in found[:3] for line in log[i : i + 25]]


def plugin_api():
    adb("forward", "tcp:21120", "tcp:21120")
    ws = websocket.create_connection("ws://127.0.0.1:21120", suppress_origin=True, timeout=10)
    data = json.loads(ws.recv())
    ws.close()
    return data


# --- Outils d'essai ---


def check(ok, what):
    line = ("OK    " if ok else "ÉCHEC ") + what
    print(line, flush=True)
    with open(f"{OUT}/resultat.txt", "a") as f:
        f.write(line + "\n")
    if not ok:
        failures.append(what)
    return ok


def wait(what, condition, seconds=60):
    end = time.time() + seconds
    error = ""
    while time.time() < end:
        try:
            if condition():
                return check(True, what)
            error = ""
        except Exception as e:
            error = f" ({e})"
        time.sleep(1)
    screenshot("echec-" + re.sub(r"\W+", "-", what)[:40])
    return check(False, what + error)


def go(path):
    page(f"location.hash = '#{path}'; 1")
    time.sleep(2)


def click(*texts):
    """Clique sur le premier bouton visible à l'écran qui porte un de ces textes."""
    return page(f"""(() => {{
      const texts = {json.dumps(texts)};
      const el = [...document.querySelectorAll('button, a, label, .cursor-pointer')].find((b) => {{
        // Les calibrations portent aussi leur nom ou leur compte à rebours en caché
        const text = b.innerText.replace(/\\s+/g, ' ').replace(/ \\d+s$/, '').trim().replace(/^(.+) \\1$/, '$1');
        const r = b.getBoundingClientRect();
        return !b.disabled && texts.includes(text)
          && b.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2));
      }});
      el?.click();
      return !!el;
    }})()""")


def home():
    """Texte de la page, sans les marques invisibles autour des nombres."""
    return page("document.body.innerText").replace("\u2068", "").replace("\u2069", "")


def errors():
    """Erreurs de l'interface depuis le dernier appel."""
    return page("""(() => {
      const found = window.__errors ?? [];
      if (!window.__errors) {
        const keep = (e) => window.__errors.push(String(e).slice(0, 300));
        addEventListener('error', (e) => keep(e.message));
        addEventListener('unhandledrejection', (e) => keep(e.reason));
      }
      window.__errors = [];
      return found;
    })()""")


class Tracker:
    """Capteur SlimeVR : poignée de main, position sur le corps, rotation, accélération."""

    def __init__(self, part):
        self.part, self.n, self.on = part, 0, True
        self.rest()
        self.link = ToHeadset(6969)

    def rest(self):
        self.pitch, self.accel = 0.0, 0.0

    def send(self, kind, data):
        self.n += 1
        self.link.send(struct.pack(">IQ", kind, self.n) + data)

    def hello(self):
        fw = b"0.7.3"
        mac = bytes.fromhex(MACS[self.part].replace(":", ""))
        self.n = -1  # la poignée de main porte le numéro 0, comme le vrai firmware
        self.send(3, struct.pack(">IIIIIII", 4, 13, 1, 0, 0, 0, 22) + bytes([len(fw)]) + fw + mac)
        time.sleep(0.1)
        self.send(15, struct.pack(">BBBHBBB", 0, 1, 13, 0, 1, PARTS[self.part], 0))
        time.sleep(0.1)

    def tick(self):
        a = math.radians(self.pitch) / 2
        # Un seul envoi pour les deux (paquet groupé), comme le vrai firmware
        self.send(100, b"".join(struct.pack(">HI", 4 + len(data), kind) + data for kind, data in (
            (17, struct.pack(">BBffffB", 0, 1, math.sin(a), 0, 0, math.cos(a), 0)),
            (4, struct.pack(">fffB", 0, 0, self.accel, 0)),
        )))


def osc(address, *floats):
    def pad(b):
        return b + b"\0" * (4 - len(b) % 4)

    return pad(address.encode()) + pad(b"," + b"f" * len(floats)) + struct.pack(f">{len(floats)}f", *floats)


trackers = {}
head = {"y": 1.6}
playing = threading.Event()


def play():
    """Les capteurs et la tête donnée par VRChat, 50 fois par seconde."""
    vrchat = ToHeadset(9001)
    while True:
        playing.wait()
        for t in trackers.values():
            if t.on:
                t.tick()
        vrchat.send(osc("/tracking/vrsystem/head/pose", 0, head["y"], 0, 0, 0, 0))
        time.sleep(0.02)


def listen(seconds=3):
    """Dernière position de chaque partie chez VRChat, et messages par seconde."""
    raw = vrchat_receives(seconds)
    names = {number: part for part, number in VRC.items()} | {"head": "tête"}
    found = {}
    for m in re.finditer(rb"/tracking/trackers/(\w+)/position\0+,fff\0{4}", raw):
        if m.end() + 12 <= len(raw):
            found[names.get(m[1].decode(), "?")] = struct.unpack(">3f", raw[m.end() : m.end() + 12])
    return found, raw.count(b"#bundle\0") / seconds


def pose(**pitches):
    for t in trackers.values():
        t.rest()
    for part, pitch in pitches.items():
        trackers[part.replace("_", " ")].pitch = pitch
    time.sleep(2.5)


def accept_trackers():
    """L'app demande d'accepter chaque nouveau capteur."""
    log = server_log()
    waiting = [t for t in trackers.values() if f"Added sensor 0 for udp://{MACS[t.part]}" not in log]
    if waiting:
        waiting[0].hello()
        time.sleep(1)
        click("Sure!", "Oui!")
        time.sleep(0.5)
        waiting[0].hello()
    return not waiting


def resets(kind):
    return len(re.findall(rf"Reset: {kind} \([^)]*\)(?! failed)", server_log()))


def reset(kind, *button):
    """Clique sur une calibration de l'accueil et attend qu'elle soit faite."""
    done = resets(kind)
    clicked = click(*button)
    wait(f"bouton « {button[0]} »", lambda: clicked and resets(kind) > done, 15)
    time.sleep(2.5)


# --- L'essai ---


def first_launch():
    start()
    wait("OSC vers VRChat allumé tout seul au premier lancement", lambda: "Sending to port 9000 at address 127.0.0.1" in server_log())
    wait("interface affichée", lambda: len(page("document.body.innerText")) > 20)
    time.sleep(5)
    screenshot("01-premier-lancement")
    trackers.update({part: Tracker(part) for part in PARTS})
    wait("8 nouveaux capteurs acceptés dans l'app", accept_trackers, 120)


def second_launch():
    page("""localStorage.setItem('config.json', JSON.stringify({
      ...JSON.parse(localStorage.getItem('config.json') ?? '{}'), doneOnboarding: true, lang: 'fr' })); 1""")
    time.sleep(3)
    stop()
    start()
    wait("OSC toujours allumé après avoir relancé", lambda: "Sending to port 9000 at address 127.0.0.1" in server_log())
    wait("interface en français", lambda: "Accueil" in page("document.body.innerText"))
    errors()
    for t in trackers.values():
        t.hello()
    playing.set()
    wait("8 capteurs reconnus sans rien redemander", lambda: server_log().count("Added sensor 0") >= len(PARTS), 30)
    wait("8 capteurs affichés sur l'accueil", lambda: re.search("[89] capteurs assignés", home()), 30)


def osc_settings():
    check(page("""!!document.querySelector('a[href="#/onboarding/wifi-creds"]')""")
          and not page("""!!document.querySelector('a[href="#/plugins"]')"""), "menu sans la page Plugins (PC seulement)")
    go("/settings/trackers")
    check(page("""!!document.querySelector('a[href="#/settings/osc/vrchat"]')"""), "réglages OSC visibles dans le menu")
    go("/settings/osc/vrchat")
    for name in ("chest", "knees"):
        page(f"""document.querySelector('input[name="vrchat.trackers.{name}"]').click(); 1""")
        time.sleep(1)
    time.sleep(2)
    screenshot("02-reglages-osc")
    got, rate = listen()
    check(got.keys() >= VRC.keys() | {"tête"}, f"VRChat reçoit tête, torse, bassin, genoux et pieds ({', '.join(got)})")
    check(rate > 50, f"assez d'images par seconde vers VRChat ({rate:.0f})")
    go("/")


def body():
    reset("full", "Réinitialisation complète")
    screenshot("03-accueil")
    rest, _ = listen()
    print("debout :", rest)
    check(abs(rest["pied G"][1]) < 0.15 and abs(rest["pied D"][1]) < 0.15, "debout : les deux pieds au sol")
    check(rest["pied D"][0] - rest["pied G"][0] > 0.05, "pied gauche à gauche, pied droit à droite")
    # Partie bougée -> ce qui doit bouger, ce qui ne doit pas bouger
    for part, moves, still in [
        ("cuisse G", ["genou G", "pied G"], ["genou D", "pied D", "bassin", "torse"]),
        ("cuisse D", ["genou D", "pied D"], ["genou G", "pied G", "bassin", "torse"]),
        ("tibia G", ["pied G"], ["genou G", "genou D", "pied D", "bassin"]),
        ("tibia D", ["pied D"], ["genou D", "genou G", "pied G", "bassin"]),
    ]:
        pose(**{part.replace(" ", "_"): 50})
        got, _ = listen()
        d = {p: math.dist(got[p], rest[p]) for p in rest}
        ok = all(d[p] > 0.08 for p in moves) and all(d[p] < 0.06 for p in still)
        check(ok, f"bouger {part} : " + ", ".join(f"{p} {100 * v:.0f} cm" for p, v in d.items()))
    pose()
    back, _ = listen()
    worst = max(math.dist(back[p], rest[p]) for p in rest)
    check(worst < 0.03, f"revenir debout remet tout en place (écart {100 * worst:.1f} cm)")
    pose(torse=50)
    got, _ = listen()
    pose()
    back, _ = listen()
    worst = max(math.dist(back[p], rest[p]) for p in rest)
    # Un pied posé peut rester tenu jusqu'à 5 cm (LegTweaks, IMU_RELOCK_MAX_OFFSET)
    check(math.dist(got["torse"], rest["torse"]) > 0.08 and worst < 0.06, f"pencher le torse puis revenir (écart {100 * worst:.1f} cm)")


def calibrations():
    pose(torse=30, cuisse_G=-50, cuisse_D=-50, tibia_G=30, tibia_D=30)
    reset("mounting", "Corps")
    pose(pied_G=30, pied_D=30)
    reset("mounting", "Pieds")
    pose()
    reset("full", "Réinitialisation complète")
    reset("yaw", "Réinitialisation horizontale")
    done = resets("yaw")
    for _ in range(2):  # deux tapes sur le torse
        trackers["torse"].accel = 15
        time.sleep(0.05)
        trackers["torse"].accel = 0
        time.sleep(0.15)
    wait("double tape sur le torse", lambda: resets("yaw") > done, 10)


def modes():
    icons = "[...document.querySelectorAll('.bg-background-80 .cursor-pointer')]"
    before = server_config()
    for name, find in (("danse", f"{icons}.find((e) => e.querySelector('path[d^=\"M9 18.5\"]'))"),
                       ("OG", f"{icons}.find((e) => e.innerText.trim() === 'OG')")):
        def toggle():
            return page(f"(() => {{ const e = {find}; e?.click(); return !!e }})()")

        start_config = filters(server_config())
        found = toggle()
        wait(f"mode {name} allumé", lambda: found and filters(server_config()) != start_config, 15)
        screenshot(f"04-mode-{name}")
        got, _ = listen(2)
        check("pied G" in got, f"mode {name} : VRChat reçoit toujours le corps")
        toggle()
        wait(f"mode {name} éteint : réglages d'avant remis", lambda: filters(server_config()) == start_config, 15)
        time.sleep(1)
    check(filters(before) == filters(server_config()), "mêmes réglages après les modes")


def filters(config):
    m = re.search(r"^filters:\n((?: .*\n)+)", config, re.M)
    return m[1] if m else ""


def pause():
    button = """(() => { const e = document.querySelector('.w-14.h-14.cursor-pointer'); e?.click(); return !!e })()"""
    page(button)
    wait("pause", lambda: " Pause tracking" in server_log(), 10)
    frozen, _ = listen(2)
    pose(cuisse_G=50)
    got, _ = listen(2)
    check(math.dist(got["genou G"], frozen["genou G"]) < 0.02, "en pause, le corps ne bouge plus")
    page(button)
    wait("reprise", lambda: "Unpause tracking" in server_log(), 10)
    time.sleep(1)
    got, _ = listen(2)
    check(math.dist(got["genou G"], frozen["genou G"]) > 0.08, "après la pause, le corps bouge de nouveau")
    pose()


def all_pages():
    errors()
    bad = []
    for path in PAGES:
        try:
            go(path)
            text, found = page("document.body.innerText"), errors()
        except Exception as e:
            text, found = "", [str(e)]
        screenshot("page" + path.replace("/", "-"))
        if len(text) < 30 or found:
            bad.append(f"{path} : {found or 'page vide'}")
    check(not bad, f"{len(PAGES)} pages ouvertes sans erreur" + "".join(f"\n        {b}" for b in bad))
    go("/")


def proportions():
    """Proportions automatiques en entier, avec des accroupis pendant l'enregistrement."""
    go("/onboarding/body-proportions/auto")
    recording = threading.Event()

    def squat():
        t0 = time.time()
        while recording.is_set():
            a = 35 * (1 - math.cos((time.time() - t0) * 1.5))
            for part, k in (("cuisse G", -1), ("cuisse D", -1), ("tibia G", 1), ("tibia D", 1)):
                trackers[part].pitch = k * a
            head["y"] = 1.6 - 0.86 * (1 - math.cos(math.radians(a)))
            time.sleep(0.02)

    def advance():
        if click("Commencer l'enregistrement"):
            recording.set()
            threading.Thread(target=squat, daemon=True).start()
        click("J'ai tous mes capteurs", "J'ai lu les exigences", "Réinitialisation complète", "Les résultats sont corrects")
        return "Calibration terminée" in home() and "[AutoBone] Configured skeleton bone lengths" in server_log()

    wait("proportions automatiques : enregistrement, calcul et résultat gardé", advance, 240)
    recording.clear()
    time.sleep(0.2)
    head["y"] = 1.6
    pose()
    screenshot("05-proportions")
    print(*[line for line in server_log().splitlines() if "AutoBone" in line][-12:], sep="\n")
    go("/")


def lost_tracker():
    trackers["pied G"].on = False
    wait("capteur coupé : signalé", lambda: "Déconnecté" in home(), 15)
    check("pied G" in listen(2)[0], "capteur coupé : VRChat reçoit toujours le corps")
    trackers["pied G"].hello()
    trackers["pied G"].on = True
    wait("capteur revenu", lambda: "Déconnecté" not in home(), 20)


def plugins():
    check(len(plugin_api()["trackers"]) >= len(PARTS), "API des plugins : donne les capteurs")


def restarts():
    """Fenêtre recréée par Android en plein démarrage, cinq fois de suite."""
    good = 0
    for i in range(5):
        stop()
        shell(f"am start -n {APP}/dev.slimevr.android.MainActivity; cmd uimode night {'yes' if i % 2 == 0 else 'no'}")
        time.sleep(12)
        log = server_log()
        good += shell(f"pidof {APP}", check=False).strip() != "" and log.count("starting it...") == 1 and "Web Socket VR Bridge started" in log
    check(good == 5, f"fenêtre recréée pendant le démarrage : {good} démarrages propres sur 5")
    for t in trackers.values():
        t.hello()


def android_life():
    """Fenêtre redimensionnée, app fermée puis rouverte, longtemps derrière VRChat."""
    page("window.__same = true; 1")
    shell("wm size 900x700")
    time.sleep(6)
    screenshot("06-petite-fenetre")
    check(page("window.__same === true"), "redimensionner la fenêtre ne recharge pas l'interface")
    shell("wm size 1280x800")
    time.sleep(6)

    pid = shell(f"pidof {APP}").strip()
    shell("input keyevent BACK")
    time.sleep(3)
    check("pied G" in listen(2)[0], "app fermée : VRChat reçoit toujours le corps")
    start()
    time.sleep(8)
    check(shell(f"pidof {APP}").strip() == pid, "app rouverte : le même serveur continue")
    wait("app rouverte : interface revenue", lambda: re.search("[89] capteurs assignés", home()), 30)

    def memory():
        return int(re.search(r"TOTAL PSS:\s+(\d+)", shell(f"dumpsys meminfo {APP}"))[1]) // 1024

    shell("am start -a android.settings.SETTINGS")
    time.sleep(30)
    first = memory()
    time.sleep(300)
    got, rate = listen()
    last = memory()
    check("pied G" in got and rate > 50, f"5 min 30 derrière une autre app : {rate:.0f} images par seconde")
    check(last < first + 40, f"mémoire stable ({first} puis {last} Mo)")


def main():
    os.makedirs(OUT, exist_ok=True)
    install()
    threading.Thread(target=play, daemon=True).start()
    for step in (first_launch, second_launch, osc_settings, body, calibrations, modes, pause,
                 plugins, lost_tracker, all_pages, proportions, restarts, android_life):
        print(f"\n== {step.__name__}", flush=True)
        try:
            step()
        except Exception as e:
            check(False, f"{step.__name__} interrompu : {e!r}")
        if found := crashes():
            check(False, f"plantage Android pendant {step.__name__} :\n" + "\n".join(found))
            break
    log = server_log()
    with open(f"{OUT}/serveur.log", "w") as f:
        f.write(log)
    # Messages rouges connus et sans effet : bibliothèques sans journal, et film
    # brut des proportions pas gardé sur Android (pareil dans SlimeVR)
    known = "SLF4J|log4j|Failed to create the recording directory"
    severe = [line for line in log.splitlines() if "[SEVERE]" in line and not re.search(known, line)]
    check(not severe, "aucune erreur dans le journal du serveur" + "".join(f"\n        {line}" for line in severe[:8]))
    print(f"\n{len(failures)} échec(s)")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
