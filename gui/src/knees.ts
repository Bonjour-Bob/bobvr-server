// SlimeVR Mod : « Égaliser les genoux », par l'API des plugins (ws://127.0.0.1:21120).
// Assise genoux à la même hauteur, une cuisse peut sortir plus levée que l'autre
// (capteur qui glisse sur la cuisse assise, posture à la calibration). On mesure
// l'écart une fois assise, puis la cuisse trop levée est baissée d'autant plus
// qu'elle est pliée par rapport au bassin : debout ou jambes tendues (allongée
// sur le côté aussi), rien ne change.
// Quaternions [w, x, y, z], repère de BOBvr : y en haut, l'avant vers -z, x à droite.

export type Quat = [number, number, number, number];
type Vec = [number, number, number];

export const KNEES_KEY = 'bobvr-genoux-natif';
export type KneesConfig = { on: boolean; delta: number; sit: number };

const IDENTITY: Quat = [1, 0, 0, 0];

export function rotate([w, x, y, z]: Quat, v: Vec): Vec {
  const tx = 2 * (y * v[2] - z * v[1]);
  const ty = 2 * (z * v[0] - x * v[2]);
  const tz = 2 * (x * v[1] - y * v[0]);
  return [
    v[0] + w * tx + (y * tz - z * ty),
    v[1] + w * ty + (z * tx - x * tz),
    v[2] + w * tz + (x * ty - y * tx),
  ];
}

const dot = (a: Vec, b: Vec) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];

/** Pliure de la cuisse au bassin, en degrés : 0 jambe dans l'axe du bassin, 90 assise. */
export function flexion(thigh: Quat, pelvis: Quat): number {
  const d = rotate(thigh, [0, -1, 0]);
  const down = rotate(pelvis, [0, -1, 0]);
  const forward = rotate(pelvis, [0, 0, -1]);
  return (Math.atan2(dot(d, forward), dot(d, down)) * 180) / Math.PI;
}

/** Rotation (repère du monde) qui baisse la cuisse de `deg` vers l'axe du bassin, sans l'écarter. */
export function lower(pelvis: Quat, deg: number): Quat {
  if (!deg) return IDENTITY;
  const side = rotate(pelvis, [1, 0, 0]);
  const s = Math.sin((-deg * Math.PI) / 360);
  return [Math.cos((deg * Math.PI) / 360), side[0] * s, side[1] * s, side[2] * s];
}

/**
 * Corrections à envoyer. `delta` = écart mesuré assise (gauche - droite, degrés),
 * `sit` = pliure des cuisses à ce moment. La cuisse trop levée est baissée de
 * |delta| × (sa pliure / sit), au plus jusqu'à l'axe du bassin.
 */
export function corrections(
  left: Quat | null,
  right: Quat | null,
  pelvis: Quat | null,
  delta: number,
  sit: number
): Record<'LEFT_UPPER_LEG' | 'RIGHT_UPPER_LEG', Quat> {
  const out = { LEFT_UPPER_LEG: IDENTITY, RIGHT_UPPER_LEG: IDENTITY };
  const [name, thigh] =
    delta > 0
      ? (['LEFT_UPPER_LEG', left] as const)
      : (['RIGHT_UPPER_LEG', right] as const);
  if (!thigh || !pelvis || !delta) return out;
  const f = flexion(thigh, pelvis);
  const amount = Math.min(
    Math.abs(delta) * Math.min(1, Math.max(0, f / Math.max(sit, 30))),
    Math.max(f, 0)
  );
  out[name] = lower(pelvis, amount);
  return out;
}

// Bassin : hanche, sinon taille, sinon torse
const PELVIS = ['HIP', 'WAIST', 'CHEST', 'UPPER_CHEST'];

export const kneesState = {
  connected: false,
  left: null as Quat | null,
  right: null as Quat | null,
  pelvis: null as Quat | null,
  config: { on: true, delta: 0, sit: 90 } as KneesConfig,
};
const listeners = new Set<() => void>();
const notify = () => listeners.forEach((f) => f());
export const onKneesChange = (f: () => void) => {
  listeners.add(f);
  return () => {
    listeners.delete(f);
  };
};

export function setKneesConfig(changes: Partial<KneesConfig>) {
  kneesState.config = { ...kneesState.config, ...changes };
  try {
    localStorage.setItem(KNEES_KEY, JSON.stringify(kneesState.config));
  } catch {
    // stockage indisponible : réglage gardé jusqu'à la fermeture
  }
  notify();
}

/** Pliure actuelle des deux cuisses, ou null si un capteur manque. */
export function currentFlexions(): [number, number] | null {
  const { left, right, pelvis } = kneesState;
  if (!left || !right || !pelvis) return null;
  return [flexion(left, pelvis), flexion(right, pelvis)];
}

let started = false;
export function startKneeLeveling() {
  if (started) return;
  started = true;
  try {
    kneesState.config = {
      ...kneesState.config,
      ...JSON.parse(localStorage.getItem(KNEES_KEY) || '{}'),
    };
  } catch {
    // réglages illisibles : ceux par défaut
  }
  const connect = () => {
    const ws = new WebSocket('ws://127.0.0.1:21120');
    ws.onopen = () => {
      kneesState.connected = true;
      notify();
    };
    ws.onclose = () => {
      kneesState.connected = false;
      notify();
      setTimeout(connect, 2000);
    };
    ws.onmessage = (event) => {
      let trackers: Record<string, { rotation?: Quat }>;
      try {
        trackers = JSON.parse(event.data).trackers || {};
      } catch {
        return;
      }
      kneesState.left = trackers.LEFT_UPPER_LEG?.rotation ?? null;
      kneesState.right = trackers.RIGHT_UPPER_LEG?.rotation ?? null;
      kneesState.pelvis =
        PELVIS.map((p) => trackers[p]?.rotation).find(Boolean) ?? null;
      const { on, delta, sit } = kneesState.config;
      const rotations = corrections(
        kneesState.left,
        kneesState.right,
        kneesState.pelvis,
        on ? delta : 0,
        sit
      );
      ws.send(JSON.stringify({ rotations }));
      notify();
    };
  };
  connect();
}
