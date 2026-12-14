import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { atom, useAtomValue } from 'jotai';
import { BoardType } from 'solarxr-protocol';
import {
  IElectronAPI,
  PluginInfo,
  PluginStatus,
} from 'electron/preload/interface';
import { useConfig } from '@/hooks/config';
import { useElectron } from '@/hooks/electron';
import { connectedTrackersAtom } from '@/store/app-store';
import { Button } from '@/components/commons/Button';
import { CheckboxInternal } from '@/components/commons/Checkbox';
import { Typography } from '@/components/commons/Typography';
import { PuzzleIcon } from '@/components/commons/icon/PuzzleIcon';
import { TrackerCard } from '@/components/tracker/TrackerCard';
import { MOD_VERSION } from '@/mod-version';

// BOBvr : plugins = programmes lances a cote de BOBvr par electron/main.
// Wrangler (fourni) envoie les manettes Nintendo en Bluetooth au serveur comme
// capteurs ; les autres sont des .exe ajoutes par l'utilisateur.

// Manettes envoyees par Wrangler. Wrangler annonce le type de carte 0
// (inconnu) : on le reconnait a son nom de firmware.
const wranglerTrackersAtom = atom((get) =>
  get(connectedTrackersAtom).filter(
    ({ device }) =>
      device?.hardwareInfo?.officialBoardType === BoardType.WRANGLER ||
      device?.hardwareInfo?.firmwareVersion === 'slimevr-wrangler'
  )
);

// Ce que les mods peuvent utiliser (window.BOBvr) : React de l'app pour
// afficher leurs propres elements, et la version de BOBvr.
declare global {
  interface Window {
    BOBvr: {
      version: string;
      React: typeof React;
      createRoot: typeof createRoot;
    };
  }
}
window.BOBvr = { version: MOD_VERSION, React, createRoot };

// Un mod charge ne peut pas etre decharge : on recharge l'interface pour l'enlever
const loadedMods = new Set<string>();

async function loadMod(api: IElectronAPI, id: string) {
  if (loadedMods.has(id)) return;
  loadedMods.add(id);
  const { script, style } = await api.pluginMod(id);
  if (style) {
    const el = document.createElement('style');
    el.dataset.bobvrMod = id;
    el.textContent = style;
    document.head.append(el);
  }
  if (script) {
    // Une erreur du mod reste dans le mod (script a part), l'app continue
    const el = document.createElement('script');
    el.dataset.bobvrMod = id;
    el.textContent = script;
    document.head.append(el);
  }
}

/** Lance les plugins actives et charge les mods (au demarrage, et quand on en active un). */
export function PluginsLauncher() {
  const { config } = useConfig();
  const electron = useElectron();
  const enabled = config?.enabledPlugins ?? [];

  useEffect(() => {
    if (!electron.isElectron) return;
    const { api } = electron;
    api.plugins('list').then((plugins) =>
      plugins
        .filter((p) => enabled.includes(p.id))
        .forEach((p) => {
          if (p.exe) api.plugin(p.id, 'start');
          if (p.mod) loadMod(api, p.id);
        })
    );
  }, [enabled.join()]);

  return null;
}

function JoyconIcon() {
  return (
    <svg
      viewBox="0 0 32 64"
      width="32"
      height="64"
      xmlns="http://www.w3.org/2000/svg"
    >
      <path
        className="fill-background-50"
        d="M8 2h16v60H8C4.7 62 2 59.3 2 56V8c0-3.3 2.7-6 6-6Z"
      />
      <path className="fill-accent-background-20" d="M24 2h4v60h-4z" />
      <circle className="fill-background-20" cx="14" cy="16" r="5" />
      <circle className="fill-background-30" cx="14" cy="32" r="2" />
      <circle className="fill-background-30" cx="10" cy="36" r="2" />
      <circle className="fill-background-30" cx="18" cy="36" r="2" />
      <circle className="fill-background-30" cx="14" cy="40" r="2" />
    </svg>
  );
}

function PluginCard({
  plugin,
  onRemove,
}: {
  plugin: PluginInfo;
  onRemove: () => void;
}) {
  const { config, setConfig } = useConfig();
  const electron = useElectron();
  const enabledList = config?.enabledPlugins ?? [];
  const enabled = enabledList.includes(plugin.id);
  const controllers = useAtomValue(wranglerTrackersAtom).length;
  const [status, setStatus] = useState<PluginStatus>('missing');

  useEffect(() => {
    if (!electron.isElectron || !plugin.exe) return;
    const check = () =>
      electron.api.plugin(plugin.id, 'status').then(setStatus);
    check();
    const timer = setInterval(check, 2000);
    return () => clearInterval(timer);
  }, [plugin.id]);

  const toggle = async (on: boolean) => {
    // Le lancement est fait par PluginsLauncher
    if (!on && electron.isElectron && plugin.exe)
      electron.api.plugin(plugin.id, 'stop').then(setStatus);
    await setConfig({
      enabledPlugins: on
        ? [...enabledList, plugin.id]
        : enabledList.filter((id) => id !== plugin.id),
    });
    if (!on && loadedMods.has(plugin.id)) location.reload();
  };

  const wrangler = plugin.id === 'wrangler';
  const missingId = wrangler
    ? 'plugins-status-missing'
    : 'plugins-custom-status-missing';

  return (
    <div className="flex gap-4 items-center bg-background-60 rounded-lg p-5">
      <div className="shrink-0 w-8 flex justify-center fill-background-30">
        {wrangler ? <JoyconIcon /> : <PuzzleIcon />}
      </div>
      <div className="flex flex-col gap-1 grow min-w-0">
        {wrangler ? (
          <Typography bold id="plugins-wrangler-name" />
        ) : (
          <Typography bold>{plugin.name}</Typography>
        )}
        {wrangler ? (
          <Typography color="secondary" id="plugins-wrangler-description" />
        ) : (
          <Typography color="secondary" truncate={!plugin.description}>
            {plugin.description ?? plugin.exe ?? ''}
          </Typography>
        )}
        {plugin.mod && enabled && (
          <Typography color="text-status-success" id="plugins-mod-loaded" />
        )}
        {!plugin.exe ? null : status === 'missing' ? (
          <Typography color="text-status-critical" id={missingId} />
        ) : (
          enabled &&
          (status === 'running' ? (
            <Typography
              color="text-status-success"
              id={
                wrangler
                  ? 'plugins-status-running'
                  : 'plugins-custom-status-running'
              }
              vars={{ count: controllers }}
            />
          ) : (
            <Typography
              color="text-status-warning"
              id="plugins-status-stopped"
            />
          ))
        )}
      </div>
      {!plugin.builtin && (
        <Button variant="tertiary" onClick={onRemove} id="plugins-remove" />
      )}
      <div className="flex flex-col items-center w-24 shrink-0">
        <CheckboxInternal
          variant="toggle"
          name={`plugin-${plugin.id}`}
          checked={enabled}
          onChange={(e) => toggle(e.currentTarget.checked)}
        />
        <Typography
          color="secondary"
          id={enabled ? 'plugins-enabled' : 'plugins-disabled'}
        />
      </div>
    </div>
  );
}

export function PluginsPage() {
  const { config, setConfig } = useConfig();
  const electron = useElectron();
  const [plugins, setPlugins] = useState<PluginInfo[]>([]);

  useEffect(() => {
    if (electron.isElectron) electron.api.plugins('list').then(setPlugins);
  }, []);

  const remove = async (id: string) => {
    if (!electron.isElectron) return;
    setPlugins(await electron.api.plugins('remove', id));
    await setConfig({
      enabledPlugins: (config?.enabledPlugins ?? []).filter((p) => p !== id),
    });
    if (loadedMods.has(id)) location.reload();
  };

  return (
    <div className="flex flex-col gap-2 p-4 xs:p-6 w-full max-w-4xl">
      <Typography variant="main-title" id="plugins-title" />
      <Typography color="secondary" id="plugins-description" />
      <div className="flex flex-col gap-3 mt-4">
        {plugins.map((plugin) => (
          <PluginCard
            key={plugin.id}
            plugin={plugin}
            onRemove={() => remove(plugin.id)}
          />
        ))}
      </div>
      {electron.isElectron && (
        <div className="flex flex-col gap-2 mt-4 items-start">
          <Button
            variant="secondary"
            onClick={async () => setPlugins(await electron.api.plugins('add'))}
            id="plugins-add"
          />
          <Typography color="secondary" id="plugins-add-description" />
        </div>
      )}
    </div>
  );
}

/** Section "Capteurs Bluetooth" de la page Connecter les capteurs. */
export function BluetoothTrackersSection() {
  const { config } = useConfig();
  const trackers = useAtomValue(wranglerTrackersAtom);
  if (!config?.enabledPlugins?.includes('wrangler')) return null;

  return (
    <div className="flex flex-col gap-2 xs:col-span-2 bg-background-60 rounded-xl p-5">
      <Typography variant="section-title" id="plugins-bluetooth-title" />
      <Typography
        color="secondary"
        whitespace="whitespace-pre-wrap"
        id="plugins-bluetooth-description"
      />
      {trackers.length === 0 ? (
        <Typography id="plugins-bluetooth-none" />
      ) : (
        <div className="grid lg:grid-cols-2 gap-2">
          {trackers.map(({ tracker, device }) => (
            <TrackerCard
              key={`${device?.id?.id}-${tracker.trackerId?.trackerNum}`}
              tracker={tracker}
              device={device}
              smol
            />
          ))}
        </div>
      )}
    </div>
  );
}
