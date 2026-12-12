import {
  OpenDialogOptions,
  OpenDialogReturnValue,
  SaveDialogOptions,
  SaveDialogReturnValue,
} from 'electron';

export type ServerStatusEvent = {
  type: 'stdout' | 'stderr' | 'error' | 'terminated' | 'other';
  message: string;
};

export type OSStats = {
  type: 'linux' | 'windows' | 'macos' | 'unknown';
};

export interface CrossStorage {
  set(key: string, value: unknown): Promise<void>;
  get<T>(key: string): Promise<T | undefined>;
  delete(key: string): Promise<boolean>;
  save(): Promise<boolean>;
}

export type GHGet =
  | { type: 'fw-releases' }
  | { type: 'asset'; url: string }
  // SlimeVR Mod : site de BOBvr, pour savoir s'il y a une mise a jour
  | { type: 'mod-site' };
export type GHReturn = {
  ['mod-site']: { json: string | null; html: string | null };
  asset: [number, string][] | null;
  ['fw-releases']:
    | {
        assets: { browser_download_url: string; name: string; digest: string }[];
        prerelease: boolean;
        tag_name: string;
        body: string;
      }[]
    | null;
};

// BOBvr : plugins = programmes a cote, lances avec BOBvr
// 'wrangler' (fourni avec BOBvr) ou un plugin ajoute (custom-...)
export type PluginId = string;
export type PluginInfo = {
  id: string;
  name: string;
  // Programme lance a cote de BOBvr
  exe?: string;
  builtin: boolean;
  description?: string;
  // Mod : script / style charges dans l'interface
  mod: boolean;
};
export type PluginMod = { script?: string; style?: string };
export type PluginAction = 'start' | 'stop' | 'status';
// missing : le programme n'est pas dans l'installation
export type PluginStatus = 'running' | 'stopped' | 'missing';

export type DiscordPresence =
  | { enable: false }
  | { enable: true; activity: string; iconText: string | undefined };

export interface IElectronAPI {
  onServerStatus: (cb: (data: ServerStatusEvent) => void) => () => void;
  openUrl: (url: string) => Promise<void>;
  osStats: () => Promise<OSStats>;
  openLogsFolder: () => Promise<void>;
  openConfigFolder: () => Promise<void>;
  close: () => void;
  hide: () => void;
  minimize: () => void;
  toggleMaximize: () => void;
  showDecorations: (decorations: boolean) => void;
  setTranslations: (translations: Record<string, string>) => void;
  i18nOverride: () => Promise<string | false>;
  getStorage: (type: 'settings' | 'cache') => Promise<CrossStorage>;
  openDialog: (options: OpenDialogOptions) => Promise<OpenDialogReturnValue>;
  saveDialog: (options: SaveDialogOptions) => Promise<SaveDialogReturnValue>;
  log: (type: 'info' | 'error' | 'warn', ...args: unknown[]) => void;
  openFile: (path: string) => void;
  ghGet: <T extends GHGet>(options: T) => Promise<GHReturn[T['type']]>;
  setPresence: (options: DiscordPresence) => void;
  getInstallDir: () => Promise<string>;
  isSteam: () => Promise<boolean>;
  plugin: (id: PluginId, action: PluginAction) => Promise<PluginStatus>;
  plugins: (action: 'list' | 'add' | 'remove', id?: PluginId) => Promise<PluginInfo[]>;
  pluginMod: (id: PluginId) => Promise<PluginMod>;
}

declare global {
  interface Window {
    electronAPI: IElectronAPI;
  }
}
