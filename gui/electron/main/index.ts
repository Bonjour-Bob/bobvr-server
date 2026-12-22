import {
  app,
  BrowserWindow,
  dialog,
  Menu,
  nativeImage,
  net,
  protocol,
  screen,
  shell,
  Tray,
} from 'electron';
import { IPC_CHANNELS } from '../shared';
import path, { basename, dirname, extname, join } from 'path';
import open from 'open';
import trayIcon from '../resources/icons/icon.png?asset';
import appleTrayIcon from '../resources/icons/Square30x30Logo.png?asset';
import { readFile, stat } from 'fs/promises';
import { pathToFileURL } from 'node:url';
import { getPlatform, handleIpc, isPortAvailable } from './utils';
import {
  findServerJar,
  findSystemJRE,
  getExeFolder,
  getGuiDataFolder,
  getLogsFolder,
  getServerDataFolder,
  getWindowStateFile,
} from './paths';
import { initStores } from './store';
import { closeLogger, logger } from './logger';

import { ChildProcess, spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { discordPresence } from './presence';
import { options } from './cli';
import { ServerStatusEvent } from 'electron/preload/interface';
import { mkdir, rm, writeFile } from 'node:fs/promises';
import { installZipPlugin } from './plugin-zip';
import { startSteamVrOverlay } from './steamvr-overlay';
import { MenuItem } from 'electron/main';

type Stores = Awaited<ReturnType<typeof initStores>>;
let stores: Stores;

// Fixes colors looking washed on linux
// Might affect hdr
if (process.platform === 'linux') {
  app.commandLine.appendSwitch('disable-features', 'WaylandWpColorManagerV1');
  app.commandLine.appendSwitch('force-color-profile', 'srgb');
}

app.setPath('userData', getGuiDataFolder());
app.setPath('sessionData', join(getGuiDataFolder(), 'electron'));

protocol.registerSchemesAsPrivileged([
  {
    scheme: 'app',
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      corsEnabled: true,
      stream: true,
    },
  },
]);

let mainWindow: BrowserWindow | null = null;

// SlimeVR Mod : site de BOBvr (mises a jour)
const MOD_SITE = 'https://bonjour-bobvr.netlify.app';

handleIpc(IPC_CHANNELS.GH_FETCH, async (e, options) => {
  if (options.type === 'mod-site') {
    // version.json si le site en a un, sinon la page d'accueil
    const text = (url: string) =>
      fetch(`${url}?t=${Date.now()}`)
        .then((res) => (res.ok ? res.text() : null))
        .catch(() => null);
    let json = await text(`${MOD_SITE}/version.json`);
    // Un site qui renvoie sa page pour toute adresse n'a pas de vrai version.json
    try {
      if (json) JSON.parse(json);
    } catch {
      json = null;
    }
    const html = json ? null : await text(MOD_SITE);
    return { json, html };
  }
  if (options.type === 'fw-releases') {
    return fetch(
      'https://api.github.com/repos/SlimeVR/SlimeVR-Tracker-ESP/releases'
    ).then((res) => res.json());
  }
  if (options.type === 'asset') {
    if (
      !options.url.startsWith(
        'https://github.com/SlimeVR/SlimeVR-Tracker-ESP/releases/download'
      )
    )
      return null;
    return fetch(options.url).then((res) => res.json());
  }
});

handleIpc(IPC_CHANNELS.OS_STATS, async () => {
  return {
    type: getPlatform(),
  };
});

handleIpc(IPC_CHANNELS.I18N_OVERRIDE, async () => {
  const overridefile = join(getServerDataFolder(), 'override.ftl');
  const exists = await stat(overridefile)
    .then(() => true)
    .catch(() => false);

  if (!exists) return false;
  return readFile(overridefile, { encoding: 'utf-8' });
});

handleIpc(IPC_CHANNELS.LOG, (e, type, ...args) => {
  let payload: Record<string, unknown> = {};
  const messageParts: unknown[] = [];

  args.forEach((arg) => {
    if (arg instanceof Error) {
      payload.err = arg;
    } else if (typeof arg === 'object' && arg !== null) {
      payload = { ...payload, ...arg };
    } else {
      messageParts.push(arg);
    }
  });

  const msg = messageParts.join(' ');

  switch (type) {
    case 'error':
      logger.error(payload, msg);
      break;
    case 'warn':
      logger.warn(payload, msg);
      break;
    default:
      logger.info(payload, msg);
  }
});

handleIpc(IPC_CHANNELS.OPEN_URL, (e, url) => {
  const allowedUrls = [
    /^steam:\/\//,
    /^ms-settings:network$/,
    /^https:\/\/(?:.+\.)?slimevr\.dev(?:\/.+)?$/,
    /^https:\/\/github\.com\/SlimeVR(?:\/.+)?$/,
    /^https:\/\/discord\.gg\/slimevr$/,
  ];
  if (allowedUrls.find((a) => url.match(a))) open(url);
  else logger.error({ url }, 'attempted to open non-whitelisted URL');
});

handleIpc(IPC_CHANNELS.STORAGE, async (e, { type, method, key, value }) => {
  const store = stores[type];
  if (!store) throw new Error(`Storage type ${type} not found`);

  switch (method) {
    case 'get':
      return store.get(key!);
    case 'set':
      return store.set(key!, value);
    case 'delete':
      return store.delete(key!);
    case 'save':
      return store.save();
  }
});

handleIpc(IPC_CHANNELS.DISCORD_PRESENCE, async (e, options) => {
  if (options.enable) {
    if (!discordPresence.state.ready) await discordPresence.connect();
    discordPresence.updateActivity(options.activity, options.iconText);
  } else if (discordPresence.state.ready) {
    discordPresence.destroy();
  }
});

handleIpc(IPC_CHANNELS.OPEN_FILE, (e, folder) => {
  const requestedPath = path.resolve(folder);

  const isAllowed = [getServerDataFolder(), getGuiDataFolder(), getLogsFolder()].some(
    (parent) => {
      const absoluteParent = path.resolve(parent);
      const relative = path.relative(absoluteParent, requestedPath);
      return !relative.includes('..') && !path.isAbsolute(relative);
    }
  );

  if (isAllowed) {
    shell.openPath(requestedPath);
  } else {
    logger.error({ path: requestedPath }, 'Blocked unauthorized path');
  }
});

handleIpc(IPC_CHANNELS.GET_FOLDER, (e, folder) => {
  switch (folder) {
    case 'config':
      return getGuiDataFolder();
    case 'logs':
      return getLogsFolder();
    case 'exe':
      return getExeFolder();
  }
});

handleIpc(IPC_CHANNELS.IS_STEAM, () => {
  return options.steam;
});

// BOBvr : plugins, des programmes lances a cote de BOBvr. Wrangler (manettes
// Nintendo en Bluetooth) est dans le dossier "plugins" de l'installation, les
// autres sont des .exe ou des .zip choisis par l'utilisateur (gardes ici, cote
// Electron : l'interface ne peut faire lancer qu'un programme choisi dans la
// fenetre). Un .zip est decompresse dans <donnees>/plugins/<id> (dir).
// script / style : mod charge dans l'interface (fichiers du zip)
type CustomPlugin = {
  id: string;
  name: string;
  exe?: string;
  description?: string;
  dir?: string;
  script?: string;
  style?: string;
};
const customPlugins = () => stores.settings.get<CustomPlugin[]>('plugins') ?? [];
const pluginExe = (id: string) =>
  id === 'wrangler'
    ? join(getExeFolder(), 'plugins', 'slimevr-wrangler.exe')
    : customPlugins().find((p) => p.id === id)?.exe;
const pluginProcesses = new Map<string, ChildProcess>();

handleIpc(IPC_CHANNELS.PLUGIN_LIST, async (e, action, id) => {
  if (action === 'add') {
    const result = await dialog.showOpenDialog({
      properties: ['openFile'],
      filters: [{ name: 'Programme ou zip', extensions: ['exe', 'zip'] }],
    });
    const file = result.filePaths[0];
    const newId = `custom-${Date.now()}`;
    const name = file ? basename(file, extname(file)) : '';
    if (result.canceled || !file) {
      // rien
    } else if (extname(file).toLowerCase() === '.zip') {
      const dir = join(getGuiDataFolder(), 'plugins', newId);
      const zip = await installZipPlugin(file, dir);
      if (zip) {
        stores.settings.set('plugins', [
          ...customPlugins(),
          {
            id: newId,
            name: zip.name ?? name,
            description: zip.description,
            exe: zip.exe,
            script: zip.script,
            style: zip.style,
            dir,
          },
        ]);
      } else {
        dialog.showErrorBox(
          'BOBvr',
          `Impossible d'utiliser ${basename(file)} : ni programme (.exe) ni mod dedans, ou plugin.json / zip abime.`
        );
      }
    } else if (!customPlugins().some((p) => p.exe === file)) {
      stores.settings.set('plugins', [
        ...customPlugins(),
        { id: newId, name, exe: file },
      ]);
    }
  } else if (action === 'remove' && id) {
    pluginProcesses.get(id)?.kill();
    pluginProcesses.delete(id);
    // Dossier d'un zip : decompresse par BOBvr, donc supprime avec le plugin
    const dir = customPlugins().find((p) => p.id === id)?.dir;
    if (dir)
      await rm(dir, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 });
    stores.settings.set(
      'plugins',
      customPlugins().filter((p) => p.id !== id)
    );
  }
  return [
    {
      id: 'wrangler',
      name: 'Wrangler Joycon',
      exe: pluginExe('wrangler'),
      builtin: true,
      mod: false,
    },
    ...customPlugins().map((p) => ({
      id: p.id,
      name: p.name,
      description: p.description,
      exe: p.exe,
      builtin: false,
      mod: !!(p.script || p.style),
    })),
  ];
});

// Code et style d'un mod, lus dans le dossier du plugin
handleIpc(IPC_CHANNELS.PLUGIN_MOD, async (e, id) => {
  const plugin = customPlugins().find((p) => p.id === id);
  const read = (file?: string) =>
    file ? readFile(file, 'utf-8').catch(() => undefined) : undefined;
  return { script: await read(plugin?.script), style: await read(plugin?.style) };
});

handleIpc(IPC_CHANNELS.PLUGIN, (e, id, action) => {
  const exe = pluginExe(id);
  if (!exe) return 'missing';
  if (action === 'stop') {
    pluginProcesses.get(id)?.kill();
    pluginProcesses.delete(id);
  } else if (action === 'start' && !pluginProcesses.has(id) && existsSync(exe)) {
    // Pas de windowsHide : il cacherait aussi la fenetre du programme
    const child = spawn(exe, [], { cwd: dirname(exe), shell: false });
    const forget = () => {
      if (pluginProcesses.get(id) === child) pluginProcesses.delete(id);
    };
    child.on('error', (err) => {
      logger.error({ err, id }, 'Plugin failed');
      forget();
    });
    child.on('exit', forget);
    pluginProcesses.set(id, child);
  }
  if (pluginProcesses.has(id)) return 'running';
  return existsSync(exe) ? 'stopped' : 'missing';
});

const defaultWindowState: {
  width: number;
  height: number;
  x?: number;
  y?: number;
} = {
  width: 1289.0,
  height: 709.0,
  x: undefined,
  y: undefined,
};

const windowState = await readFile(getWindowStateFile(), {
  encoding: 'utf-8',
})
  .then((data) => JSON.parse(data))
  .catch(() => {
    logger.error('Failed to load window state, using defaults');
    return defaultWindowState;
  });

const MIN_WIDTH = 393;
const MIN_HEIGHT = 667;

function validateWindowState(state: typeof defaultWindowState) {
  if (state.x === undefined || state.y === undefined) {
    return state;
  }

  const displays = screen.getAllDisplays();

  const isVisible = displays.some((display) => {
    return (
      state.x! >= display.bounds.x &&
      state.y! >= display.bounds.y &&
      state.x! + state.width <= display.bounds.x + display.bounds.width &&
      state.y! + state.height <= display.bounds.y + display.bounds.height
    );
  });

  const minWidth = MIN_WIDTH;
  const minHeight = MIN_HEIGHT;

  if (!isVisible || state.width < minWidth || state.height < minHeight) {
    return defaultWindowState;
  }

  return state;
}

const saveWindowState = async () => {
  await mkdir(dirname(getWindowStateFile()), { recursive: true });
  await writeFile(getWindowStateFile(), JSON.stringify(windowState), {
    encoding: 'utf-8',
  });
};

function createWindow() {
  const validatedState = validateWindowState(windowState);

  mainWindow = new BrowserWindow({
    width: validatedState.width,
    height: validatedState.height,
    x: validatedState.x,
    y: validatedState.y,
    minHeight: MIN_HEIGHT,
    minWidth: MIN_WIDTH,
    movable: true,
    frame: false,
    roundedCorners: true,
    // SlimeVR Mod : icone de Bob dans la barre des taches
    icon: trayIcon,
    webPreferences: {
      preload: join(__dirname, '../preload/index.js'),
      nodeIntegration: false,
      contextIsolation: true,
      devTools: true,
      // SlimeVR Mod : la musique de demarrage joue sans clic
      autoplayPolicy: 'no-user-gesture-required',
    },
  });

  if (process.env.ELECTRON_RENDERER_URL) {
    mainWindow.loadURL(process.env.ELECTRON_RENDERER_URL);
    mainWindow.webContents.openDevTools();
  } else {
    mainWindow.loadURL('app://./index.html');
  }

  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  handleIpc('window-actions', (e, action) => {
    if (mainWindow === null) return;
    switch (action) {
      case 'close':
        mainWindow.close();
        break;
      case 'hide':
        mainWindow.hide();
        break;
      case 'minimize':
        mainWindow.minimize();
        break;
      case 'toggle-maximize':
        if (mainWindow.isMaximized()) mainWindow.unmaximize();
        else mainWindow.maximize();
        break;
    }
  });

  handleIpc('open-dialog', (e, options) => dialog.showOpenDialog(options));
  handleIpc('save-dialog', (e, options) => dialog.showSaveDialog(options));

  const icon = nativeImage.createFromPath(
    getPlatform() === 'macos' ? appleTrayIcon : trayIcon
  );
  const tray = new Tray(icon);
  tray.setToolTip('SlimeVR');
  tray.on('click', () => {
    mainWindow?.show();
  });
  const contextMenu = Menu.buildFromTemplate([
    {
      label: 'Show',
      click: () => {
        mainWindow?.show();
      },
    },
    {
      label: 'Hide',
      click: () => {
        mainWindow?.hide();
      },
    },
    { role: 'quit' },
  ]);
  tray.setContextMenu(contextMenu);

  const updateWindowState = () => {
    if (!mainWindow) return;

    windowState.minimized = mainWindow.isMinimized();
    if (!mainWindow.isMinimized() && !mainWindow.isMaximized()) {
      const bounds = mainWindow.getBounds();
      windowState.width = bounds.width;
      windowState.height = bounds.height;
      windowState.x = bounds.x;
      windowState.y = bounds.y;
    }
  };

  mainWindow.on('move', updateWindowState);
  mainWindow.on('resize', updateWindowState);
  mainWindow.on('minimize', updateWindowState);
  mainWindow.on('maximize', updateWindowState);

  mainWindow.webContents.on('context-menu', (event, params) => {
    const menu = new Menu();

    menu.append(
      new MenuItem({
        label: 'Inspect Element',
        click: () => {
          mainWindow?.webContents.inspectElement(params.x, params.y);
        },
      })
    );

    menu.append(new MenuItem({ type: 'separator' }));
    menu.append(new MenuItem({ label: 'Copy', role: 'copy' }));
    menu.append(new MenuItem({ label: 'Paste', role: 'paste' }));

    if (mainWindow) menu.popup({ window: mainWindow });
  });
}

const checkEnvironmentVariables = () => {
  const disallowedVars = ['_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS'];

  const set = disallowedVars.filter((env) => !!process.env[env]);
  if (set.length > 0) {
    dialog.showErrorBox(
      'SlimeVR',
      `You have environment variables ${set.join(', ')} set, which may cause the SlimeVR Server to fail to launch properly.`
    );
    app.quit();
  }
};

const isServerRunning = async () => !(await isPortAvailable(21110));

const spawnServer = async () => {
  if (options.skipServerIfRunning && (await isServerRunning())) {
    logger.info(
      { skipServerIfRunning: options.skipServerIfRunning },
      'Server is already running, skipping server start'
    );
    return;
  }

  const serverJar = findServerJar();
  if (!serverJar) {
    logger.info('server jar not found, skipping');
    return;
  }
  const sharedDir = dirname(serverJar);
  const javaBin = await findSystemJRE(sharedDir);
  if (!javaBin) {
    dialog.showErrorBox(
      'SlimeVR',
      'Unable to find a compatible Java version, please download Java 17 or higher'
    );
    app.quit();
    return;
  }

  logger.info({ javaBin, serverJar }, 'Found Java and server jar');
  const platform = getPlatform();

  const serverArgs = ['-Xmx128M', '-jar', serverJar];
  if (options.steam) serverArgs.push('--steam');
  if (options.install) serverArgs.push('--install');
  if (options.noUdev) serverArgs.push('--no-udev');

  serverArgs.push('run');

  const serverProcess = spawn(javaBin, serverArgs, {
    cwd: sharedDir,
    shell: false,
    // Never show a console window for the Java server
    windowsHide: true,
    env:
      platform === 'windows'
        ? {
            ...process.env,
            APPDATA: app.getPath('appData'),
            LOCALAPPDATA: process.env['USERPROFILE']
              ? path.join(process.env['USERPROFILE'], 'AppData', 'Local')
              : undefined,
          }
        : undefined,
  });

  const sendToWindow = (event: ServerStatusEvent) => {
    if (mainWindow && !mainWindow.webContents.isDestroyed()) {
      mainWindow.webContents.send(IPC_CHANNELS.SERVER_STATUS, event);
    }
  };

  serverProcess.stdout?.on('data', (message) => {
    sendToWindow({ message: message.toString(), type: 'stdout' });
  });

  serverProcess.stderr?.on('data', (message) => {
    sendToWindow({ message: message.toString(), type: 'stderr' });
  });

  serverProcess.on('error', (err) => {
    logger.info({ err }, 'Error launching the java server');
    if (!isQuitting) app.quit();
  });

  serverProcess.on('exit', () => {
    logger.info('Server process exiting');
  });

  const exited = new Promise<void>((resolve) => serverProcess.once('exit', resolve));

  return {
    process: serverProcess,
    close: () => serverProcess.kill(),
    waitForExit: () => exited,
  };
};

const createFolders = async () => {
  await mkdir(getServerDataFolder(), { recursive: true });
  await mkdir(getGuiDataFolder(), { recursive: true });
};

let isQuitting = false;

app.whenReady().then(async () => {
  protocol.handle('app', (request) => {
    const { pathname } = new URL(request.url);
    const filePath = path.normalize(join(__dirname, '../renderer', pathname));
    return net.fetch(pathToFileURL(filePath).toString(), { headers: request.headers });
  });

  try {
    await createFolders();
  } catch (err) {
    logger.error(err, 'Failed to initialize stores');
    dialog.showErrorBox(
      'SlimeVR',
      'Failed to initialize application storage. Please make sure the application has write permissions to its data folder.'
    );
    app.quit();
    return;
  }

  stores = await initStores();
  checkEnvironmentVariables();
  const server = await spawnServer();

  createWindow();
  // BOBvr : onglet dans le menu de SteamVR
  const steamVrOverlay =
    mainWindow &&
    startSteamVrOverlay(
      join(getExeFolder(), 'steamvr', 'BOBvr-SteamVR.exe'),
      mainWindow
    );

  logger.info('SlimeVR started!');

  app.on('window-all-closed', () => {
    app.quit();
  });

  app.on('before-quit', async (event) => {
    if (isQuitting) return;
    isQuitting = true;
    event.preventDefault();
    logger.info('App quitting, saving...');
    server?.close();
    pluginProcesses.forEach((child) => child.kill());
    steamVrOverlay?.kill();
    await server?.waitForExit();
    await stores.settings.save();
    await stores.cache.save();
    discordPresence.destroy();
    await saveWindowState();
    await closeLogger();
    app.exit(0);
  });
});
