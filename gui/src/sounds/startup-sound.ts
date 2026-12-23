// SlimeVR Mod : son de demarrage au choix (Reglages > Interface > Apparence).
// Le fichier choisi est garde dans IndexedDB, son nom dans la config.
const STORE = 'startup-sound';
const KEY = 'custom';
const MAX_DURATION_MS = 10_000;

const result = <T>(request: IDBRequest<T>) =>
  new Promise<T>((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });

async function openStore(mode: IDBTransactionMode) {
  const request = indexedDB.open('bobvr-sounds', 1);
  request.onupgradeneeded = () => request.result.createObjectStore(STORE);
  const db = await result(request);
  return db.transaction(STORE, mode).objectStore(STORE);
}

export const saveStartupSound = async (file: File) =>
  result((await openStore('readwrite')).put(file, KEY));
export const deleteStartupSound = async () =>
  result((await openStore('readwrite')).delete(KEY));
export const loadStartupSound = async (): Promise<File | undefined> =>
  result((await openStore('readonly')).get(KEY));

/** Joue le son (celui de Bob sans fichier) et renvoie de quoi l'arreter */
export async function playStartupSound(volume: number, file?: File) {
  const audio = new Audio(
    file ? URL.createObjectURL(file) : '/sounds/bob-demarrage.mp3'
  );
  audio.volume = volume;
  await audio.play();
  setTimeout(() => audio.pause(), MAX_DURATION_MS);
  return () => audio.pause();
}
