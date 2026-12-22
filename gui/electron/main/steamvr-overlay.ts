import { BrowserWindow, NativeImage } from 'electron';
import { ChildProcess, spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { createInterface } from 'node:readline';
import { logger } from './logger';

// BOBvr dans le menu de SteamVR : BOBvr-SteamVR.exe (resources/steamvr/overlay.c)
// cree l'onglet, on lui envoie les images de la fenetre pendant que l'onglet
// est ouvert, et il renvoie les gestes du laser.
const FRAME_MS = 50;

export function startSteamVrOverlay(
  exe: string,
  window: BrowserWindow
): ChildProcess | undefined {
  if (!existsSync(exe)) return;
  const child = spawn(exe, [], { windowsHide: true });
  const { webContents } = window;

  let latest: NativeImage | null = null;
  let busy = false;
  let timer: NodeJS.Timeout | undefined;
  let putBack: (() => void) | undefined;
  let button: 'leftbuttondown' | undefined;
  let x = 0;
  let y = 0;

  // Une fenetre reduite ou cachee derriere le jeu n'est plus dessinee : on la
  // remet devant sur le bureau, sans lui donner le focus
  const bringUp = () => {
    window.showInactive();
    window.moveTop();
  };

  const sendFrame = () => {
    if (!latest || busy) return;
    const { width, height } = latest.getSize();
    const pixels = latest.toBitmap();
    latest = null;
    if (!width || pixels.length !== width * height * 4) return;
    const size = Buffer.alloc(8);
    size.writeUInt32LE(width, 0);
    size.writeUInt32LE(height, 4);
    child.stdin.write(size);
    busy = !child.stdin.write(pixels);
  };

  const hidden = () => {
    if (!timer) return;
    clearInterval(timer);
    timer = undefined;
    if (window.isDestroyed()) return;
    window.off('minimize', bringUp);
    webContents.endFrameSubscription();
    putBack?.();
  };

  const shown = () => {
    if (timer || window.isDestroyed()) return;
    putBack = window.isMinimized()
      ? () => window.minimize()
      : window.isVisible()
        ? undefined
        : () => window.hide();
    bringUp();
    window.on('minimize', bringUp);
    webContents.beginFrameSubscription((image) => {
      latest = image;
    });
    timer = setInterval(sendFrame, FRAME_MS);
  };

  const mouse = (type: 'mouseMove' | 'mouseDown' | 'mouseUp') =>
    webContents.sendInputEvent({
      type,
      x,
      y,
      button: type === 'mouseMove' && !button ? undefined : 'left',
      clickCount: type === 'mouseMove' ? 0 : 1,
      modifiers: button ? [button] : [],
    });

  child.stdin.on('drain', () => {
    busy = false;
  });
  child.stdin.on('error', () => {}); // programme ferme, voir 'exit'
  child.on('error', (err) => logger.error({ err }, 'SteamVR menu failed'));
  child.on('exit', (code) => {
    logger.info({ code }, 'SteamVR menu closed');
    hidden();
  });
  child.stderr.on('data', (text) => logger.warn(`SteamVR menu: ${text}`));
  createInterface({ input: child.stdout }).on('line', (line) => {
    if (window.isDestroyed()) return;
    const [action, a, b] = line.split(' ');
    const [width, height] = window.getContentSize();
    switch (action) {
      case 'shown':
        return shown();
      case 'hidden':
        return hidden();
      case 'move':
        x = Math.round(Number(a) * width);
        y = Math.round(Number(b) * height);
        return mouse('mouseMove');
      case 'down':
        button = 'leftbuttondown';
        return mouse('mouseDown');
      case 'up':
        mouse('mouseUp');
        button = undefined;
        return;
      case 'scroll':
        return webContents.sendInputEvent({
          type: 'mouseWheel',
          x,
          y,
          deltaX: Number(a) * 120,
          deltaY: Number(b) * 120,
          canScroll: true,
        });
    }
  });
  return child;
}
