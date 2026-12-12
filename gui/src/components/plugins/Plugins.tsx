import { useEffect, useState } from 'react';
import { atom, useAtomValue } from 'jotai';
import { BoardType } from 'solarxr-protocol';
import { PluginStatus } from 'electron/preload/interface';
import { useConfig } from '@/hooks/config';
import { useElectron } from '@/hooks/electron';
import { connectedTrackersAtom } from '@/store/app-store';
import { CheckboxInternal } from '@/components/commons/Checkbox';
import { Typography } from '@/components/commons/Typography';
import { TrackerCard } from '@/components/tracker/TrackerCard';

// BOBvr : plugins = programmes a cote de BOBvr (dossier "plugins" de
// l'installation), lances par electron/main. Un seul pour l'instant : Wrangler,
// qui envoie les manettes Nintendo en Bluetooth au serveur comme capteurs.

// Manettes envoyees par Wrangler (type de carte WRANGLER)
const wranglerTrackersAtom = atom((get) =>
  get(connectedTrackersAtom).filter(
    ({ device }) =>
      device?.hardwareInfo?.officialBoardType === BoardType.WRANGLER
  )
);

/** Lance les plugins actives (au demarrage, et quand on en active un). */
export function PluginsLauncher() {
  const { config } = useConfig();
  const electron = useElectron();
  const enabled = !!config?.wranglerPlugin;

  useEffect(() => {
    if (enabled && electron.isElectron)
      electron.api.plugin('wrangler', 'start');
  }, [enabled]);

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

export function PluginsPage() {
  const { config, setConfig } = useConfig();
  const electron = useElectron();
  const enabled = !!config?.wranglerPlugin;
  const controllers = useAtomValue(wranglerTrackersAtom).length;
  const [status, setStatus] = useState<PluginStatus>('missing');

  useEffect(() => {
    if (!electron.isElectron) return;
    const check = () =>
      electron.api.plugin('wrangler', 'status').then(setStatus);
    check();
    const timer = setInterval(check, 2000);
    return () => clearInterval(timer);
  }, []);

  const toggle = (on: boolean) => {
    setConfig({ wranglerPlugin: on });
    // Le lancement est fait par PluginsLauncher
    if (!on && electron.isElectron)
      electron.api.plugin('wrangler', 'stop').then(setStatus);
  };

  return (
    <div className="flex flex-col gap-2 p-4 xs:p-6 w-full max-w-4xl">
      <Typography variant="main-title" id="plugins-title" />
      <Typography color="secondary" id="plugins-description" />
      <div className="flex gap-4 items-center bg-background-60 rounded-lg p-5 mt-4">
        <div className="shrink-0">
          <JoyconIcon />
        </div>
        <div className="flex flex-col gap-1 grow">
          <Typography bold id="plugins-wrangler-name" />
          <Typography color="secondary" id="plugins-wrangler-description" />
          {status === 'missing' ? (
            <Typography
              color="text-status-critical"
              id="plugins-status-missing"
            />
          ) : (
            enabled &&
            (status === 'running' ? (
              <Typography
                color="text-status-success"
                id="plugins-status-running"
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
        <div className="flex flex-col items-center w-24 shrink-0">
          <CheckboxInternal
            variant="toggle"
            name="wrangler-plugin"
            checked={enabled}
            onChange={(e) => toggle(e.currentTarget.checked)}
          />
          <Typography
            color="secondary"
            id={enabled ? 'plugins-enabled' : 'plugins-disabled'}
          />
        </div>
      </div>
    </div>
  );
}

/** Section "Capteurs Bluetooth" de la page Connecter les capteurs. */
export function BluetoothTrackersSection() {
  const { config } = useConfig();
  const trackers = useAtomValue(wranglerTrackersAtom);
  if (!config?.wranglerPlugin) return null;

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
