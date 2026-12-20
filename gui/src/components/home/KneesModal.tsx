import { useEffect, useReducer, useState } from 'react';
import { BaseModal } from '@/components/commons/BaseModal';
import { Button } from '@/components/commons/Button';
import { Typography } from '@/components/commons/Typography';
import {
  currentFlexions,
  kneesState,
  onKneesChange,
  setKneesConfig,
} from '@/knees';

const fmt = (deg: number) => `${Math.abs(deg).toFixed(1).replace('.', ',')}°`;

// SlimeVR Mod : fenêtre « Égaliser les genoux » (voir knees.ts)
export function KneesModal({
  isOpen,
  onClose,
}: {
  isOpen: boolean;
  onClose: () => void;
}) {
  const [, redraw] = useReducer((n: number) => n + 1, 0);
  const [message, setMessage] = useState('');
  useEffect(() => onKneesChange(redraw), []);

  // Mesure pendant 1,5 s, assise, genoux à la même hauteur
  const measure = () => {
    const samples: [number, number][] = [];
    setMessage('Mesure… ne bouge pas.');
    const timer = setInterval(() => {
      const f = currentFlexions();
      if (f) samples.push(f);
    }, 50);
    setTimeout(() => {
      clearInterval(timer);
      if (samples.length < 10)
        return setMessage(
          'Pas de mesure : il faut les deux capteurs de cuisse et un capteur de hanche, taille ou torse.'
        );
      const avg = (i: number) =>
        samples.reduce((s, x) => s + x[i], 0) / samples.length;
      const l = avg(0);
      const r = avg(1);
      if (Math.min(l, r) < 45)
        return setMessage(
          'Assieds-toi d’abord, les cuisses à plat, puis appuie à nouveau.'
        );
      setKneesConfig({ delta: l - r, sit: (l + r) / 2, on: true });
      setMessage(
        `Écart mesuré : ${fmt(l - r)} (${l > r ? 'gauche' : 'droite'} plus haute). C’est corrigé.`
      );
    }, 1500);
  };

  const { connected, config } = kneesState;
  const f = currentFlexions();
  const gap = f && f[0] - f[1];
  const side = config.delta > 0 ? 'gauche' : 'droite';

  return (
    <BaseModal isOpen={isOpen} onRequestClose={onClose}>
      <div className="flex flex-col gap-3 max-w-md">
        <Typography variant="main-title" bold>
          Égaliser les genoux
        </Typography>
        {!connected && (
          <Typography color="text-status-critical">
            Pas de connexion au serveur BOBvr.
          </Typography>
        )}
        <Typography>
          1. Assieds-toi, pieds à plat, les deux genoux à la même hauteur en
          vrai.
        </Typography>
        <Typography>
          2. Appuie sur « Égaliser » et ne bouge pas pendant 2 secondes.
        </Typography>
        <Button variant="primary" disabled={!connected} onClick={measure}>
          Égaliser
        </Button>
        {message && <Typography color="secondary">{message}</Typography>}
        <label className="flex gap-2 items-center">
          <input
            type="checkbox"
            checked={config.on}
            onChange={(e) => setKneesConfig({ on: e.target.checked })}
          />
          <Typography>Correction activée</Typography>
        </label>
        <label className="flex flex-col gap-1">
          <Typography>
            {config.delta
              ? `Cuisse ${side} baissée de ${fmt(config.delta)} assise`
              : 'Aucune correction'}
          </Typography>
          <input
            type="range"
            min={-15}
            max={15}
            step={0.5}
            value={config.delta}
            aria-label="Correction des genoux"
            onChange={(e) => setKneesConfig({ delta: Number(e.target.value) })}
          />
        </label>
        <Typography color="secondary">
          Glisse à droite pour baisser la gauche, à gauche pour baisser la
          droite. Debout ou jambes tendues (même allongée sur le côté) : aucune
          correction ; elle grandit quand la cuisse se plie.
        </Typography>
        <Typography color="secondary">
          {gap === null
            ? 'Cuisses : capteurs pas encore reçus.'
            : `Maintenant, sans correction : ${
                Math.abs(gap) < 0.5
                  ? 'genoux à la même hauteur'
                  : `${gap > 0 ? 'gauche' : 'droite'} plus haute de ${fmt(gap)}`
              }.`}
        </Typography>
        <div className="flex gap-3 justify-end">
          <Button
            variant="tertiary"
            onClick={() => {
              setKneesConfig({ delta: 0 });
              setMessage('Correction remise à zéro.');
            }}
          >
            Remettre à zéro
          </Button>
          <Button variant="secondary" onClick={onClose}>
            Fermer
          </Button>
        </div>
      </div>
    </BaseModal>
  );
}
