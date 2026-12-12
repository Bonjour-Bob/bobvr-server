import { spawn } from 'node:child_process';
import { mkdir, readdir, readFile, rm } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { join, relative, resolve, sep } from 'node:path';

// BOBvr : plugin en .zip. Le zip est decompresse dans son propre dossier, puis
// on prend le programme indique par un plugin.json ({ name, description, exe })
// ou, sans plugin.json, le .exe le moins profond.
export type ZipPlugin = {
  name?: string;
  description?: string;
  exe: string;
};

// tar de Windows (bsdtar, lit les zip et refuse les chemins qui sortent du
// dossier). Pas celui du PATH : celui de Git ne lit pas les zip.
export const windowsTar = () =>
  join(process.env['SystemRoot'] ?? 'C:\\Windows', 'System32', 'tar.exe');

const extract = (tar: string, zip: string, dir: string) =>
  new Promise<boolean>((done) => {
    const child = spawn(tar, ['-xf', zip, '-C', dir], { windowsHide: true });
    child.on('error', () => done(false));
    child.on('exit', (code) => done(code === 0));
  });

const inside = (dir: string, file: string) => {
  const rel = relative(dir, file);
  return rel !== '' && !rel.startsWith('..') && !rel.startsWith(sep);
};

/** Decompresse le zip dans dir (cree) ; null (et dir supprime) si rien a lancer. */
export async function installZipPlugin(
  zip: string,
  dir: string,
  tar = windowsTar()
): Promise<ZipPlugin | null> {
  await mkdir(dir, { recursive: true });
  try {
    if (!(await extract(tar, zip, dir))) throw new Error('extract');
    const files = (await readdir(dir, { recursive: true })).map((f) => join(dir, f));
    const depth = (f: string) => relative(dir, f).split(sep).length;
    const manifestFile = files
      .filter((f) => f.endsWith(`${sep}plugin.json`))
      .sort((a, b) => depth(a) - depth(b))[0];
    if (manifestFile) {
      const m = JSON.parse(await readFile(manifestFile, 'utf-8'));
      const exe = resolve(manifestFile, '..', String(m.exe ?? ''));
      if (!inside(dir, exe) || !existsSync(exe)) throw new Error('manifest exe');
      return {
        name: typeof m.name === 'string' ? m.name : undefined,
        description: typeof m.description === 'string' ? m.description : undefined,
        exe,
      };
    }
    const exe = files
      .filter((f) => f.toLowerCase().endsWith('.exe'))
      .sort((a, b) => depth(a) - depth(b))[0];
    if (!exe) throw new Error('no exe');
    return { exe };
  } catch {
    await rm(dir, { recursive: true, force: true });
    return null;
  }
}
