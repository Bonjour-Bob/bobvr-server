import { useContext, useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useLocalization } from '@fluent/react';
import { FluentResource } from '@fluent/bundle';
import { useSetAtom } from 'jotai';
import { atomWithStorage } from 'jotai/utils';
import { LangContext } from '@/i18n/config';
import { Typography } from '@/components/commons/Typography';

// SlimeVR Mod : réglages avancés cachés par défaut (page plus simple), sauf
// sur Quest, où l'OSC (seul lien avec VRChat) en fait partie
export const advancedSettingsAtom = atomWithStorage(
  'bobvr-reglages-avances',
  !!window.__ANDROID__
);

type Place = {
  prefix: string;
  to: string;
  scrollTo?: string;
  section: string; // id l10n du nom de la section
  advanced?: boolean;
};

// Quel texte va avec quelle page (les noms des textes commencent pareil)
const PLACES: Place[] = [
  {
    prefix: 'settings-general-steamvr',
    to: '/settings/trackers',
    scrollTo: 'steamvr',
    section: 'settings-sidebar-steamvr',
  },
  {
    prefix: 'settings-stay_aligned',
    to: '/settings/trackers',
    scrollTo: 'stayaligned',
    section: 'settings-sidebar-stay_aligned',
  },
  {
    prefix: 'settings-general-tracker_mechanics',
    to: '/settings/trackers',
    scrollTo: 'mechanics',
    section: 'settings-sidebar-tracker_mechanics',
    advanced: true,
  },
  {
    prefix: 'settings-general-fk_settings',
    to: '/settings/trackers',
    scrollTo: 'fksettings',
    section: 'settings-sidebar-fk_settings',
    advanced: true,
  },
  {
    prefix: 'settings-general-gesture_control',
    to: '/settings/trackers',
    scrollTo: 'gestureControl',
    section: 'settings-sidebar-gesture_control',
    advanced: true,
  },
  {
    prefix: 'settings-general-interface',
    to: '/settings/interface',
    section: 'settings-sidebar-interface',
  },
  {
    prefix: 'settings-interface',
    to: '/settings/interface',
    section: 'settings-sidebar-interface',
  },
  {
    prefix: 'settings-home',
    to: '/settings/interface/home',
    scrollTo: 'home',
    section: 'settings-sidebar-home',
  },
  {
    prefix: 'settings-tracking_checklist',
    to: '/settings/interface/home',
    scrollTo: 'checklist',
    section: 'settings-sidebar-checklist',
  },
  {
    prefix: 'settings-osc-router',
    to: '/settings/osc/router',
    scrollTo: 'router',
    section: 'settings-sidebar-osc_router',
    advanced: true,
  },
  {
    prefix: 'settings-osc-vrchat',
    to: '/settings/osc/vrchat',
    scrollTo: 'vrchat',
    section: 'settings-sidebar-osc_trackers',
    advanced: true,
  },
  {
    prefix: 'settings-osc-vmc',
    to: '/settings/osc/vmc',
    scrollTo: 'vmc',
    section: 'settings-sidebar-osc_vmc',
    advanced: true,
  },
  {
    prefix: 'settings-serial',
    to: '/settings/serial',
    section: 'settings-sidebar-serial',
    advanced: true,
  },
  {
    prefix: 'settings-utils-advanced',
    to: '/settings/advanced',
    section: 'settings-sidebar-advanced',
    advanced: true,
  },
];

// Textes de la page Danse (écrits en français dans le mod, pas traduits)
const DANCE = [
  'Danse',
  'Réactivité des mouvements',
  'Pieds et sol',
  'Bloquer au sol',
  'Correction de glissade',
  'Pied à plat',
  'Estimation des orteils',
  'Corps',
  'Dérive',
  'Recentrage',
];

type Entry = {
  text: string;
  find: string; // début du texte tel qu'il s'affiche, pour le retrouver sur la page
  place: Omit<Place, 'prefix'>;
};

const clean = (text: string) =>
  text
    .replace(/<[^>]*>/g, '')
    .replace(/\s+/g, ' ')
    .trim();
const fold = (text: string) =>
  text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();

export function SettingsSearch() {
  const { l10n } = useLocalization();
  const { currentLocales } = useContext(LangContext);
  const navigate = useNavigate();
  const setAdvanced = useSetAtom(advancedSettingsAtom);
  const [ids, setIds] = useState<string[]>([]);
  const [query, setQuery] = useState('');

  useEffect(() => {
    fetch(`/i18n/${currentLocales[0]}/translation.ftl`)
      .then((r) => r.text())
      .then((text) => setIds(new FluentResource(text).body.map((m) => m.id)))
      .catch(() => setIds([]));
  }, [currentLocales]);

  const entries = useMemo(() => {
    const list: Entry[] = DANCE.map((text) => ({
      text,
      find: text,
      place: { to: '/settings/dance', section: 'settings-sidebar-dance' },
    }));
    for (const id of ids) {
      const place = PLACES.find((p) => id.startsWith(p.prefix));
      if (!place) continue;
      const raw = l10n.getString(id);
      if (!raw || raw === id || raw.includes('{')) continue;
      const text = clean(raw);
      if (text.length < 3) continue;
      list.push({ text, find: clean(raw.split('<')[0]).slice(0, 24), place });
    }
    return list;
  }, [ids, l10n]);

  const results = useMemo(() => {
    const words = fold(query)
      .split(' ')
      .filter((w) => w.length > 1);
    if (!words.length) return [];
    const seen = new Set<string>();
    return entries
      .filter((e) => words.every((w) => fold(e.text).includes(w)))
      .sort((a, b) => a.text.length - b.text.length) // les titres courts d'abord
      .filter((e) => !seen.has(e.text) && seen.add(e.text))
      .slice(0, 12);
  }, [entries, query]);

  const open = (entry: Entry) => {
    if (entry.place.advanced) setAdvanced(true);
    setQuery('');
    navigate(entry.place.to, {
      state: { scrollTo: entry.place.scrollTo, find: entry.find },
    });
  };

  return (
    <div className="flex flex-col gap-2">
      <input
        type="search"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter' && results[0]) open(results[0]);
        }}
        placeholder="Rechercher…"
        aria-label="Rechercher un réglage"
        className="w-full px-3 py-2 rounded-lg bg-background-60 text-standard placeholder:text-background-30 focus:outline focus:outline-accent-background-30"
      />
      {query.trim().length > 1 && (
        <div className="flex flex-col gap-1">
          {results.length === 0 && (
            <Typography color="secondary">Aucun réglage trouvé</Typography>
          )}
          {results.map((entry) => (
            <button
              key={entry.text + entry.place.to}
              type="button"
              onClick={() => open(entry)}
              className="text-left px-3 py-2 rounded-lg hover:bg-background-60"
            >
              <Typography>{entry.text.slice(0, 90)}</Typography>
              <Typography color="secondary" variant="vr-accessible">
                {l10n.getString(entry.place.section)}
              </Typography>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
