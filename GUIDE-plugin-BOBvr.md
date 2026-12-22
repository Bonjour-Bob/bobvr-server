# Faire un plugin pour BOBvr — guide complet

À donner tel quel à une autre conversation Claude, avec les deux exemples du dossier `plugins/`. Tout ce qui est écrit ici vient du code de BOBvr (dépôt `Bonjour-Bob/bobvr-server`, branche `main`). Les plugins existent depuis la **0.9.4** et marchent aussi en **0.9.4.1**. Ils ne marchent pas sur une version plus ancienne ni sur BOBvr 1.1. L'API des plugins (section 5 bis) demande la **0.9.4.1** : l'installeur 0.9.4 publié le 14 décembre 2026 ne l'a pas.

---

## 1. Ce qu'est un plugin

Un plugin est **un fichier .zip** que l'utilisateur ajoute dans BOBvr : page **Plugins** (icône de pièce de puzzle dans le menu) → **Ajouter un plugin** → choisir le .zip → l'activer.

Un plugin peut contenir, au choix, une seule de ces deux parties ou les deux :

- **un programme** (`exe`) : un .exe Windows lancé à côté de BOBvr tant que le plugin est activé ;
- **un mod** (`script` et/ou `style`) : du JavaScript et/ou du CSS chargés **dans l'interface de BOBvr**, pour y ajouter des boutons, des panneaux, etc.

Un plugin ne modifie jamais les fichiers de BOBvr. Il ajoute des choses à côté.

## 2. Le contenu du zip

```
MonPlugin.zip
└── MonPlugin/             (un dossier racine est conseillé, il n'est pas obligatoire)
    ├── plugin.json
    ├── MonPlugin.exe      (facultatif)
    └── mod/
        ├── mod.js         (facultatif)
        └── mod.css        (facultatif)
```

### `plugin.json`

```json
{
  "name": "Mon plugin",
  "description": "Ce que fait le plugin, en une ou deux phrases.",
  "exe": "MonPlugin.exe",
  "script": "mod/mod.js",
  "style": "mod/mod.css"
}
```

Règles exactes (fichier `gui/electron/main/plugin-zip.ts`) :

- BOBvr cherche le `plugin.json` **le moins profond** du zip.
- `exe`, `script` et `style` sont des chemins **relatifs au dossier du plugin.json**. Chacun est facultatif, mais **il en faut au moins un**.
- Chaque fichier indiqué **doit exister** et **rester dans le dossier du plugin**. Un chemin avec `..` qui sort du dossier est refusé.
- `name` et `description` sont affichés sur la page Plugins. Sans `name`, BOBvr prend le nom du fichier zip.
- **Sans `plugin.json`** : BOBvr lance le `.exe` le moins profond du zip. S'il n'y en a pas, le plugin est refusé.
- Si quelque chose ne va pas, BOBvr affiche : « Impossible d'utiliser … : ni programme (.exe) ni mod dedans, ou plugin.json / zip abîmé », et supprime ce qu'il a décompressé.
- Le zip est décompressé par le `tar.exe` de Windows (`C:\Windows\System32\tar.exe`) dans :
  `%APPDATA%\dev.slimevr.SlimeVR\plugins\custom-<horodatage>\`
  Ce chemin fait **environ 90 caractères**. Les chemins de fichiers à l'intérieur du zip doivent donc rester sous **environ 160 caractères**, à cause de la limite Windows de 260.

### Cycle de vie

- **Retirer** un plugin **supprime son dossier**. **Mettre à jour** un plugin = le retirer, puis ajouter le nouveau zip.
- Conséquence : **ne jamais garder de données dans le dossier du plugin**. Les mettre ailleurs, par exemple dans `Documents\<nom du plugin>\`, pour qu'elles survivent aux mises à jour. Un mod peut aussi utiliser `localStorage` (gardé par BOBvr, même après une mise à jour du plugin).

## 3. Le programme (`exe`)

Ce que fait BOBvr (fichier `gui/electron/main/index.ts`, canal `plugin`) :

- Il lance l'exe **sans argument**, avec comme dossier courant **le dossier de l'exe**, sans shell.
- Il le lance **au démarrage de BOBvr** si le plugin est activé, et **quand on l'active**.
- Il l'arrête **quand on le désactive, quand on le retire et quand BOBvr se ferme**, avec `kill()`. Cela tue **seulement ce processus, pas ses processus enfants**. Si l'exe en lance d'autres (Python, un serveur…), il doit les mettre dans un **Job Windows** avec `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`, pour qu'ils meurent avec lui. Le lanceur en C du plugin « IA caméras » fait exactement ça : voir `launcher/launcher.c` dans son zip.
- La fenêtre **n'est pas cachée** : un exe « console » ouvre une fenêtre noire. Pour un programme invisible, compiler en sous-système **GUI**, par exemple avec mingw : `-mwindows`.
- La page Plugins affiche « lancé » ou « arrêté » selon que le processus tourne.

Contraintes :

- **Windows 64 bits.** Le PC de l'utilisateur **n'a pas forcément Python, Node ou .NET**. Le plugin doit tout apporter avec lui. Exemple : le plugin IA caméras embarque son propre Python (voir la section 7).
- **Rien à installer à la main.** Pas de .bat à lancer, pas de pip, pas de console. Un téléchargement automatique au premier lancement est acceptable s'il est indiqué dans l'interface.

## 4. Le mod (`script` / `style`)

Ce que fait BOBvr (fichier `gui/src/components/plugins/Plugins.tsx`, fonction `loadMod`) :

- Il lit les fichiers et ajoute une balise `<style>` puis une balise `<script>` à la fin du `<head>` de l'interface : **une fois par session**, au démarrage, ou quand on active le plugin.
- Le script est un **script classique, pas un module**. Donc pas d'`import` : tout doit tenir dans **un seul fichier**. L'entourer d'une fonction `(() => { … })();` pour ne pas polluer la page.
- Les mods sont chargés **une fois l'interface connectée au serveur BOBvr** (elle s'affiche alors normalement). Avant, ils ne sont pas encore là.
- Une erreur dans le mod reste dans le mod : l'app continue de tourner.
- **Désactiver ou retirer un mod chargé recharge l'interface**, pour l'enlever proprement.

Ce que le mod peut utiliser :

```js
window.BOBvr = {
  version,      // "0.9.4.1" (la version de BOBvr)
  React,        // le React de BOBvr
  createRoot,   // react-dom/client
};
```

- **Pas de Node** : pas de `require`, pas d'accès aux fichiers. L'interface est isolée (contextIsolation).
- **Pas de CSP** : `fetch` et `WebSocket` vers `127.0.0.1` marchent. C'est comme ça qu'un mod parle à son exe (section 6) ou au serveur BOBvr (sections 5 et 5 bis).
- L'interface est servie depuis `app://./index.html`, donc l'origine des requêtes est `app://.`. En développement, c'est `http://localhost:5173`.
- **Ne pas dépendre des classes CSS ni de la structure HTML internes de BOBvr** : elles peuvent changer. Le plus sûr est de créer **son propre élément**, par exemple un bouton flottant en bas à droite qui ouvre un panneau, et d'y monter React avec `createRoot`.
- Couleurs du thème, à utiliser pour suivre le thème choisi par l'utilisateur. Le format est `r, g, b`, donc on écrit `rgb(var(--nom))` :
  - fonds : `--background-10` à `--background-90` (l'ordre clair/sombre dépend du thème) ;
  - accent : `--accent-background-10` à `--accent-background-50` ;
  - texte : `--default-color` ;
  - états : `--success`, `--warning`, `--critical`.
- L'interface est en **français**, le mod doit l'être aussi.
- Si plusieurs plugins mettent un bouton flottant, décaler le sien (`right`, `bottom`) pour qu'ils ne se cachent pas.

**Exemple minimal complet (testé dans BOBvr 0.9.4.1)** : zip prêt à installer `plugins/exemple-1-bouton.zip` (`plugin.json`, `mod.js`, `mod.css`). Il ajoute un bouton « Bonjour » en bas à droite qui ouvre un petit panneau.

## 5. Parler au serveur BOBvr (trackers, resets, réglages)

- Le serveur écoute en **WebSocket sur `ws://127.0.0.1:21110`**, avec le protocole **SolarXR** : des messages binaires **FlatBuffers**, pas du JSON.
- Les schémas sont dans le dépôt `Bonjour-Bob/bobvr-server`, branche `main`, dossier `solarxr-protocol/schema/`. Il faut prendre **ceux-là** : la version 0.9 de BOBvr est basée sur SlimeVR v21, et d'autres versions du protocole ne sont pas compatibles.
- Ce qu'on peut faire :
  - **lire** en continu (data feed) : rotation de chaque tracker, position calculée, `linear_acceleration` (m/s², gravité retirée), `raw_acceleration`, `raw_angular_velocity`, température, ticks par seconde, état ; et les os du squelette (rotation, position de la tête…) ;
  - **déclencher les resets** (`ResetRequest` : Yaw, Full, Mounting) ;
  - **changer les réglages** (`ChangeSettingsRequest`) et les **proportions** (`ChangeSkeletonConfigRequest`) ;
  - **assigner un tracker** à une partie du corps, avec son orientation de montage (`AssignTrackerRequest`).
- Pour **lire les rotations ou corriger un tracker**, le plus simple est l'**API des plugins** (section 5 bis), en JSON. SolarXR sert pour le reste (resets, réglages…). On ne peut pas imposer de positions : le serveur les calcule à partir des rotations.
- Générer le code SolarXR :
  - **Python** : `flatc --python --gen-object-api --gen-all` sur les schémas. flatc 22.10.26 oublie des imports, qu'il faut ajouter à la main. Le plus simple est de **réutiliser le dossier `solarxr_protocol/`** du plugin IA caméras, déjà corrigé et testé, ainsi que `ia/slimevr.py`, qui montre comment s'abonner au data feed et faire un reset.
  - **JavaScript dans le mod** : il n'y a pas de bibliothèque SolarXR dans `window.BOBvr`. Il faut empaqueter `flatbuffers` et le code TypeScript généré dans **un seul fichier**, avec esbuild par exemple, ou laisser l'exe s'en occuper.

## 5 bis. API des plugins : lire et corriger les trackers (`ws://127.0.0.1:21120`)

Dans BOBvr 0.9.4.1 et plus (fichier `server/core/src/main/java/dev/slimevr/websocketapi/PluginAPI.kt`). Elle s'utilise en **JSON**, depuis un mod (`new WebSocket('ws://127.0.0.1:21120')` dans `mod.js`) ou depuis un exe.

- **BOBvr envoie toutes les 50 ms** les trackers placés sur le corps, avec leur rotation **avant** les corrections des plugins. Les quaternions sont au format `[w, x, y, z]`, dans le repère du monde : y vers le haut, l'avant vers -z, x à droite ; debout, un os pointe vers (0, -1, 0).
  `{"trackers": {"LEFT_UPPER_LEG": {"rotation": [w, x, y, z]}, "HIP": {...}, ...}}`
- **Le plugin envoie** une rotation à appliquer par-dessus un tracker, dans le repère du monde (multipliée à gauche). `[1, 0, 0, 0]` veut dire « pas de correction » :
  `{"rotations": {"LEFT_UPPER_LEG": [w, x, y, z]}}`
  La correction est appliquée dans `Tracker.getRotation()`. Tout ce qui utilise ce tracker la prend en compte : le squelette, les réglages des jambes, SteamVR, VRChat, la vue 3D et le data feed SolarXR.
- Les noms des capteurs sont ceux de `TrackerPosition` : `HEAD`, `CHEST`, `UPPER_CHEST`, `WAIST`, `HIP`, `LEFT_UPPER_LEG`, `RIGHT_LOWER_LEG`, `LEFT_FOOT`, `LEFT_HAND`…
- **Les corrections d'un plugin sont retirées quand il se déconnecte** : un plugin éteint ou planté ne laisse rien derrière lui.
- L'API écoute seulement sur `127.0.0.1`. Les connexions venant de pages web sont refusées : seuls les programmes (sans en-tête Origin) et l'interface de BOBvr (`app://`, ou `http://localhost` en développement) sont acceptés.
- Pour une correction qui dépend de la pose (par exemple « seulement assise »), le plugin la recalcule à chaque message reçu et la renvoie aussitôt.
- **Attention au repère** : une correction « dans le monde » tourne autour d'un axe fixe de la pièce. Une correction qui doit suivre le corps (par exemple « plier la cuisse ») doit prendre son axe dans le capteur lui-même ou dans le bassin (`rotate(q, [1, 0, 0])` = axe gauche-droite du capteur), sinon elle part de travers quand on est allongé.
- Deux plugins qui corrigent le même capteur se battent : un seul plugin par capteur.
- La 0.9.4.1 n'égalise pas les cuisses toute seule (la correction par la pose de ski a été retirée) : pour un genou plus haut que l'autre, utiliser le plugin « Égaliser les genoux ».
- **Exemple complet (testé dans BOBvr 0.9.4.1)** : zip `plugins/exemple-2-capteurs.zip`. Un bouton « Capteurs » ouvre un panneau qui affiche l'angle de chaque capteur avec la verticale, et une case « Essai : pencher le torse de 10° vers l'avant » qui envoie une vraie correction (axe pris dans le capteur), retirée quand on décoche.

## 6. Faire parler le mod et l'exe

La méthode éprouvée, celle du plugin IA caméras :

- L'exe ouvre un **petit serveur HTTP sur `127.0.0.1:<port>`**. Choisir un port à soi : 21190 est déjà pris par IA caméras, 21110 et 21120 par BOBvr.
- Le mod fait des `fetch` vers ce port : il lit l'état toutes les secondes et envoie des POST pour les actions.
- **Sécurité, obligatoire** : n'importe quel site web ouvert dans le navigateur peut aussi envoyer des requêtes à `127.0.0.1`. Il faut donc :
  - refuser les requêtes dont l'en-tête `Origin` n'est pas `app://.` (ou `http://localhost:5173` en développement). **Ne jamais accepter `null`** : un site web peut l'envoyer depuis une iframe isolée ;
  - exiger `Content-Type: application/json` ;
  - écouter seulement sur `127.0.0.1`, jamais sur `0.0.0.0`.
- Les images en direct (aperçu caméra…) passent bien en MJPEG (`multipart/x-mixed-replace`) dans une simple balise `<img>`.

## 7. Embarquer Python sans rien installer (recette du plugin IA caméras)

1. **Python** : prendre un CPython Windows portable de *python-build-standalone* (GitHub `astral-sh/python-build-standalone`, fichier `cpython-3.12.*-x86_64-pc-windows-msvc-install_only_stripped.tar.gz`), vérifier son SHA256 et le mettre dans `python/`.
2. **Paquets** : depuis n'importe quel système, `pip install --target python/Lib/site-packages --platform win_amd64 --python-version 3.12 --implementation cp --only-binary=:all: <paquets>`.
3. Si un paquet a besoin de `msvcp140.dll`, copier les DLL du paquet `msvc-runtime` à côté de `python.exe`.
4. Retirer ce qui ne sert pas (tests, pip, tcl/tk) et prendre les versions légères (par exemple `opencv-python-headless`), pour garder le zip petit et les chemins courts.
5. **Lanceur** : un petit exe en C, sous-système GUI, qui met Python dans un Job (section 3) et lance `python\pythonw.exe -E -s -m monpaquet`. `-E -s` évite d'être gêné par un autre Python installé sur le PC.
6. Les gros fichiers (modèles d'IA…) peuvent être **téléchargés par le programme au premier lancement**, en l'indiquant dans l'interface.
7. Vérifier que le chemin le plus long dans le zip plus les 90 caractères du dossier plugins reste sous 260.

Résultat pour IA caméras : un zip de 85 Mo, ajouté en un clic, qui marche sur le PC de l'utilisateur sans rien installer.

## 8. Tester avant de livrer

- `node --check mod/mod.js` : pas d'erreur de syntaxe.
- Décompresser le zip avec `tar -xf` (bsdtar) comme BOBvr, puis vérifier que `plugin.json` pointe vers des fichiers qui existent.
- Lancer la partie programme hors de BOBvr et vérifier qu'elle démarre et qu'elle s'arrête.
- Si possible, charger le mod dans l'interface de BOBvr. Les sources de l'interface sont dans le dépôt, dossier `gui` : on peut la lancer avec vite (port 5173), un faux serveur WebSocket sur 21110 qui accepte la connexion, un faux 21120 qui envoie des trackers, puis injecter `mod.css` et `mod.js` dans la page (Playwright `addStyleTag` / `addScriptTag`) : `window.BOBvr` y est déjà.
- Dire clairement à l'utilisateur ce qui n'a pas pu être testé sur son vrai matériel.

## 9. Pour l'utilisateur, à la livraison

1. BOBvr → Plugins → Ajouter un plugin → choisir le zip → activer.
2. S'il y a un mod, il apparaît tout de suite dans l'interface, par exemple sous forme de bouton.
3. Pour mettre à jour : retirer l'ancien plugin, puis ajouter le nouveau zip. Les données rangées hors du dossier du plugin sont gardées.

## 10. Exemples

Dans le dossier `plugins/` :

- `exemple-1-bouton` : un mod minimal (bouton « Bonjour » en React plus un peu de CSS) ;
- `exemple-2-capteurs` : un mod qui lit les capteurs et envoie une correction par l'API des plugins.

À télécharger dans la release [« plugins »](https://github.com/Bonjour-Bob/bobvr-server/releases/tag/plugins) (utile s'il faut un plugin avec un programme) :

- `BOBvr-Plugin-IA-cameras.zip` : un plugin complet. Il contient :
  - un exe lanceur en C (`launcher/launcher.c`) ;
  - Python embarqué ;
  - un service HTTP (`ia/service.py`) avec la vérification de l'Origin ;
  - SolarXR en Python (`ia/slimevr.py`, `solarxr_protocol/`) ;
  - un mod React avec un panneau, des alertes et l'aperçu MJPEG (`mod/mod.js`, `mod/mod.css`) ;
  - les données rangées dans `Documents\bobvr-ia`.

---

## Message à copier dans la nouvelle conversation

> Fais-moi un plugin pour BOBvr 0.9.4.1 (un mod de SlimeVR), livré en .zip prêt à installer. Le guide joint (`GUIDE-plugin-BOBvr.md`) et les deux exemples joints décrivent exactement le format des plugins et comment BOBvr les charge : suis-les à la lettre, et ne modifie pas BOBvr lui-même. Le plugin doit : **[décris ici ce que tu veux]**. Contraintes : rien à installer à la main sur mon PC (Windows 64 bits), interface en français, données gardées hors du dossier du plugin. À la fin, donne-moi le .zip, explique en 3 lignes comment l'installer, et dis-moi ce que tu n'as pas pu tester avec mon vrai matériel.
