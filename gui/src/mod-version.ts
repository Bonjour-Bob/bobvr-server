// SlimeVR Mod : numero de version affiche en haut de l'app.
// Grosse mise a jour : +0.1 (0.7 -> 0.8), major: true.
// Petite mise a jour (correctif, petit reglage) : +0.0.1 (0.7 -> 0.7.1).
// Ajouter les nouveautes en haut de MOD_CHANGELOG a chaque fois.
export const MOD_VERSION = '0.9.4.1';

export type ModChangelogEntry = {
  version: string;
  major?: boolean;
  changes: string[];
};

export const MOD_CHANGELOG: ModChangelogEntry[] = [
  {
    version: '0.9.4.1',
    changes: [
      'Genoux : la correction trouvée est gardée d’une calibration à l’autre et même après un redémarrage (chez toi, l’écart est toujours du même côté). BOBvr continue de l’ajuster quand tu es assise les pieds à plat, mais plus quand tu es à moitié sur le côté.',
      'Double tape : BOBvr attend que ta tête et ton torse ne bougent plus (1 seconde au maximum) avant de recentrer.',
      'SteamVR : l’installeur indique quel capteur est quel pied, quel genou… pour le pilote slimevr_09.',
      '« Force de la correction » (glissade) agit maintenant aussi avec des capteurs de pieds : plus bas, le pied se libère plus vite ; plus haut, il est tenu plus longtemps. Entre 20 et 30 %, rien ne change.',
      'Batterie : le pourcentage suit la vraie courbe d’une batterie (avant, 40 % était affiché alors qu’elle était presque vide).',
      'Mode OG : vraiment comme SlimeVR de base (pieds et pose allongée de Garder Aligné, bras depuis le casque, proportions automatiques, double tape).',
      'La date et l’heure de fabrication sont affichées à côté du numéro de version, pour reconnaître chaque installeur.',
      'Debout : un pied posé ne reste plus collé au sol quand tu te tournes ou te déplaces doucement (il attendait 30 cm d’écart, maintenant 15), donc tes pieds ne finissent plus collés ou croisés.',
      'Double tape debout : les jambes sont ouvertes jusqu’à environ 26 cm entre les chevilles si elles étaient plus serrées (20 cm avant).',
      'Double tape couchée : tourner la tête sur l’oreiller ne fait plus tourner tout le corps ni les hanches de travers. BOBvr aligne maintenant la ligne du corps, même un peu relevée, roulée ou sur le côté.',
      'Double tape debout ou assise : tes pieds et tes jambes gardent leur ouverture naturelle (jusqu’à 35°) au lieu d’être refermés, et « Garder Aligné » ne les referme plus petit à petit. Si tes pieds sont trop proches au moment de la double tape debout, BOBvr écarte un peu les deux jambes, aussi dans la vue 3D.',
      'Vue 3D : les mains sont un simple trait au bout du bras, sans les doigts.',
      'Son de démarrage : tu peux régler le volume (tu l’entends en le changeant).',
      'Pieds posés : un pied posé à plat reste au sol. S’accroupir puis se relever vite, bouger les hanches genoux fléchis ou regarder vers le bas ne le fait plus décoller ni bouger, et c’est le corps qui suit au lieu des jambes qui se plient.',
      'Jambes à la même hauteur debout : après un accroupi, chaque pied gardait la hauteur où il s’était bloqué (jusqu’à 6 cm d’un côté). Allongée sur le dos ou le ventre, les deux jambes posées sont aussi remises à la même hauteur.',
      'Genoux à la même hauteur : dès que tu es assise ou accroupie avec les deux pieds à plat, BOBvr mesure l’écart entre tes deux cuisses et le corrige en quelques secondes, tout seul et à chaque fois. Debout, rien n’est ajouté.',
      'Onglet BOBvr dans le menu de SteamVR : beaucoup plus fluide (il était limité à 20 images par seconde).',
      'Sous la vue 3D : il reste le mode danse et le mode OG. Le mode lap dance est retiré (s’il était allumé, tes réglages d’avant reviennent tout seuls).',
      'Son de démarrage : tu peux le couper ou mettre le tien (Réglages > Interface > Apparence).',
      'Plus d’avertissement quand Standable est installé.',
      'Attribuer des capteurs : toutes les parties du corps sont toujours affichées, tu mets tes capteurs où tu veux, dans l’ordre que tu veux.',
      'BOBvr dans le menu de SteamVR : ouvre le menu de SteamVR, l’onglet BOBvr (icône de Bob) est dans la barre du bas. Tu y vois BOBvr en direct et tu t’en sers avec le laser de la manette. BOBvr doit être lancé sur le PC.',
      'Genoux : la correction des cuisses par la pose de ski est retirée. Tes journaux montrent qu’elle se trompait (ta pose de ski n’est jamais la même) et laissait une jambe plus reculée que l’autre debout. Les cuisses sont de nouveau calibrées comme dans SlimeVR : debout, les deux jambes tendues et le poids sur les deux pieds au moment de la réinitialisation complète.',
      'Assise sur une chaise, les pieds ne passent plus à travers le sol (même avec « Bloquer au sol » éteint).',
      'Réglages : une barre de recherche en haut (tape un mot, Entrée amène au réglage et le montre). Les réglages avancés (mécaniques des capteurs, squelette, gestes, OSC, série, outils) sont cachés par défaut : case « Afficher les réglages avancés » en bas, et la recherche les ouvre quand il faut.',
      'Proportions automatiques : nouveaux mouvements à faire pendant l’enregistrement (s’accroupir bas, se pencher, s’asseoir sur une chaise et se relever), toujours sans bouger les pieds : le calcul se sert des pieds immobiles, marcher le fausserait.',
      'Double tape et réinitialisation de l’orientation : remises exactement comme avant la 0.9.4.1.',
      'Se relever d’une chaise ou d’un accroupi : les pieds restaient bloqués à la hauteur où ils étaient assis (souvent trop haut) et les jambes restaient pliées. Un pied bloqué se libère maintenant dès qu’il s’écarte de 6 cm en hauteur de sa vraie place.',
      'Vue 3D (petit personnage) : le coude est dessiné, entre l’épaule et la main, avec les longueurs de bras de tes proportions.',
      'Assise, toutes les 20 secondes, BOBvr note dans son journal la pliure des deux cuisses, l’inclinaison du bassin et l’écart de hauteur des genoux, pour trouver d’où vient l’écart des genoux.',
      'Bras : les mains sont aux vraies positions des manettes (SteamVR) et les coudes se plient naturellement entre l’épaule et la main. Les épaules suivent aussi le torse. Le réglage « Forcer les bras depuis le casque » est maintenant éteint par défaut.',
      'Vue 3D : elle reste de face à ton corps, le corps ne reste plus de travers.',
      'Proportions automatiques : chaque longueur trouvée reste à moins de 20 % des proportions humaines moyennes pour ta taille, donc plus de résultat absurde (jambes trop courtes, dos trop long…) après un enregistrement raté.',
    ],
  },
  {
    version: '0.9.4',
    changes: [
      'Nouvelle page « Plugins » (barre de gauche) : des modules optionnels qui se lancent en même temps que BOBvr. Bouton « Ajouter un plugin » pour ajouter n’importe quel programme (.exe) ou un .zip (décompressé par BOBvr, avec un plugin.json facultatif pour le nom, la description et le programme à lancer), avec son interrupteur, et « Retirer » pour l’enlever de la liste.',
      'Mods : un plugin en .zip peut modifier BOBvr lui-même. Dans son plugin.json, « script » (JavaScript) et « style » (CSS) sont chargés dans l’interface quand il est activé (éteindre le mod recharge BOBvr sans lui). Un exemple de mod avec son mode d’emploi (LISEZMOI.txt) est sur le Bureau.',
      'Plugin Wrangler Joycon : tes manettes Nintendo (Joy-Con, Joy-Con 2, manettes Pro de Switch et Switch 2) deviennent des capteurs, avec le Bluetooth du PC. Active-le dans Plugins, la fenêtre de Wrangler s’ouvre. Joy-Con : appaire-la dans le Bluetooth de Windows puis clique sur « Search for Joycons ». Joy-Con 2 : ne l’appaire pas dans Windows, garde le bouton SYNC appuyé et Wrangler la connecte tout seul. Les manettes apparaissent dans « Connecter les capteurs », section « Capteurs Bluetooth », et leur nombre s’affiche sur la page Plugins.',
      'API des plugins : les plugins peuvent maintenant corriger la rotation de n’importe quel capteur (le squelette, SteamVR, VRChat et la vue 3D suivent). Elle sert au plugin « Égaliser les genoux », pour un genou plus haut que l’autre assise ou jambe levée. Mode d’emploi pour faire un plugin : guide-plugin-bobvr.md.',
      'Garder Aligné : la posture « allongé dans le lit » a maintenant son interrupteur comme les autres (Réglages > Garder Aligné). Éteint, allongé dans le lit utilise la posture au sol, comme avant d’avoir enregistré celle du lit.',
      'Réinitialisation complète : les images de la bonne posture (de face, de côté, et la posture à éviter) s’affichent de nouveau.',
    ],
  },
  {
    version: '0.9.3',
    changes: [
      'Assis : tu peux te pencher en avant sans que le corps avance. Le dos est toujours un peu redressé, mais les hanches restent là où sont les capteurs.',
      'Dans le lit : plus de saccades quand tu bouges beaucoup les genoux. Le sol (pieds et genoux poussés vers le haut, pieds remis à plat) est ignoré quand tu es allongé, et la correction « assis sur les talons » ne se déclenche plus genoux levés ou à moitié allongé.',
      'Garder Aligné : nouvelle posture « allongé dans le lit » (Réglages > Garder Aligné). Appuie sur Enregistrer, allonge-toi sur le dos, elle est prise au bout de 5 s. Sans elle, allongé utilise la posture au sol comme avant.',
      'Mode 5 capteurs : de retour comme à l’origine, avec le capteur du torse (poitrine + jambes). Le mode « hanche seule avec torse virtuel » est retiré.',
      'Nouvelle page « Attribuer des capteurs » comme dans SlimeVR v22 : la liste des capteurs à gauche, tu les glisses sur le corps (ou clique un emplacement puis un capteur, ou tape deux fois le capteur), onglets Corps / Doigts, bouton Gauche ⇄ Droite, « Afficher toutes les parties du corps », message des capteurs qui manquent. Pour remettre un capteur dans la liste, glisse-le hors du corps.',
      'Mode fenêtre : le tableau des capteurs de l’accueil cache les colonnes qui ne rentrent pas (Type, Temp., puis Rotation…) au lieu de défiler sur le côté, le panneau de gauche est un peu plus étroit, et les boutons de réinitialisation ne débordent plus dans une petite fenêtre.',
      'Pieds (encore mieux) : un pied posé ne se libère plus sur les secousses quand tu bouges les hanches vite ou fort. Il faut qu’il se penche de plus de 20° (talon ou pointe levés) ou qu’il soit poussé un moment (un vrai pas). Tourner le pied sur place ne le libère pas. Les pieds restent aussi bloqués assis et accroupi bas, pas seulement debout (se lever d’une chaise ne fait plus glisser les pieds).',
      'Pieds qui glissent : debout aussi, tu peux faire glisser tes pieds par terre (glissés de danse, pas traînés en marchant). Le pied se libère quand il part dans une direction (sa vitesse au sol dépasse 15 cm/s), alors que les secousses d’un pied posé quand tu bouges les hanches s’annulent. Il ne se rebloque pas en plein glissé.',
      'Assis, pieds par terre : tu peux faire glisser un pied sans le lever. Assis (cuisse à plat, tibia droit), le pied se libère dès qu’il s’éloigne de 6 cm de sa place sous les hanches, et se rebloque quand la jambe s’arrête.',
      'Nouveau mode lap dance (bouton chaise sous la vue 3D, à côté de la note) : le sol compte (floor clip, les genoux et les pieds passent moins dessous quand tu es bas), à genoux les genoux restent plantés au sol avec les pieds, le dos n’est pas redressé quand tu es assis (cambrures et penchés en arrière gardés), pas de mode lit allongé au sol, lissage léger pour suivre les hanches rapides. Re-clique pour revenir à tes réglages.',
      'Se pencher en avant (debout ou assis) : les pieds restent bloqués au sol. Avant, le bassin très penché était pris pour « allongé » et les pieds glissaient.',
      'Plus fluide quand le Wi-Fi d’un capteur a un raté : pendant la coupure le membre ne part plus tout seul (plus de prédiction dans le vide), et quand il revient il glisse jusqu’à sa place au lieu de sauter (sauf en mode Origine).',
      'Les capteurs restent mieux connectés : le serveur leur parle 10 fois par seconde au lieu de 2, donc avec un Wi-Fi qui perd des paquets ils décrochent beaucoup moins souvent.',
    ],
  },
  {
    version: '0.9.2',
    changes: [
      'Debout sur une jambe en pliant l’autre genou (talon vers l’arrière) : le tibia bouge librement, il ne reste plus coincé à l’horizontale. La correction « assis sur les talons » ne s’active plus que quand les deux jambes sont repliées.',
    ],
  },
  {
    version: '0.9.1',
    changes: [
      'VRChat : quand un capteur redémarre ou perd le Wi-Fi un instant, son capteur SteamVR reste allumé, donc la jambe (ou le torse, la hanche…) ne disparaît plus à la calibration.',
      'Assis sur les talons : les jambes restent repliées droit sous le corps au lieu de se lever ou de partir sur les côtés (pour 5, 6, 8 ou 10 capteurs).',
      'Allongé ou à moitié allongé : le corps reste droit (les corrections du bassin et du dos s’arrêtent plus tôt quand on se penche en arrière).',
      'Mode normal : recentrage en douceur au double tap, comme en mode danse.',
      'Mode normal : lissage léger, plier le genou et lever la jambe est moins brusque.',
      'Au premier démarrage de cette version, l’app repasse en mode normal avec les nouveaux réglages.',
      'Correctif : quand un capteur se reconnectait, l’app pouvait sauvegarder des réglages incomplets, et en quittant le mode Origine ou Danse tout se retrouvait coupé (plus de double tap en douceur, plus de genoux étendus, prédiction au lieu du lissage). Les bons réglages du mode normal sont remis une fois.',
      'Allongé dans le lit, à moitié allongé ou accroupi bas : les pieds ne sont plus jamais bloqués au sol, donc les hanches et les jambes ne se tordent plus.',
      'Debout en pliant les genoux : relâchement des pieds plus doux (0,25 s au lieu de 0,15 s), sans blocage puis à-coup.',
    ],
  },
  {
    version: '0.9',
    major: true,
    changes: [
      'Mode 5 capteurs : torse virtuel. Les hanches sont placées à partir des jambes posées au sol et le dos se plie pour rejoindre le casque, donc les hanches bougent séparément du torse comme avec 6 capteurs.',
      'Mode normal : genoux étendus comme en mode danse (jambes plus naturelles).',
      'Nouveau bouton « OG » à côté du mode danse : mode Origine, tout comme SlimeVR de base (réglages officiels, corrections du mod coupées).',
      'Thème noir et blanc par défaut.',
    ],
  },
  {
    version: '0.8',
    major: true,
    changes: [
      'Alerte de mise à jour : l’app prévient quand une nouvelle version de BOBvr est sur le site bonjour-bobvr.netlify.app, avec un bouton pour la télécharger.',
    ],
  },
  {
    version: '0.7.2',
    changes: ['« Mise à jour » est écrit sous le bouton « ? » en haut.'],
  },
  {
    version: '0.7.1',
    changes: [
      'Après une petite mise à jour, les nouveautés de la dernière grosse mise à jour restent affichées.',
    ],
  },
  {
    version: '0.7',
    changes: ['Le bouton « ? » en haut affiche les nouveautés de chaque mise à jour.'],
  },
  {
    version: '0.6',
    major: true,
    changes: [
      'SlimeVR Mod peut se lancer tout seul au démarrage de SteamVR (à activer dans SteamVR > Réglages > Démarrage/Arrêt).',
      'L’installeur enregistre aussi SlimeVR Mod dans SteamVR.',
    ],
  },
  {
    version: '0.5',
    major: true,
    changes: [
      'Nouveau kit 8 capteurs « chevilles et coudes » : torse, hanche, cuisses, chevilles et coudes (sans pieds).',
    ],
  },
  {
    version: '0.4',
    major: true,
    changes: [
      'Kit 8 capteurs « pieds et coudes » avec le tibia estimé depuis le pied (remplacé en v0.5).',
    ],
  },
  {
    version: '0.3',
    major: true,
    changes: [
      'Blocage des pieds refait : il utilise directement les trackers de pieds, donc les pieds restent au sol même quand les hanches bougent beaucoup.',
      'Relâchement des pieds en douceur quand on les lève (plus de coupure).',
      'Mode 5 capteurs : le buste ne copie plus la hanche, les hanches bougent librement comme avec 6 capteurs.',
      'Numéro de version dans la pastille en haut.',
    ],
  },
  {
    version: '0.2 et avant',
    major: true,
    changes: [
      'Réglages de base 1:1 (suivre les trackers au plus juste), recentrage par double tap en douceur.',
      'Mode Danse (bouton en bas à gauche) avec ses propres réglages.',
      'Genoux moins entraînés par les hanches, dos moins courbé en position assise, genoux qui ne remontent plus assis sur les talons.',
      'Mode 5 capteurs avec la hanche à la place du torse.',
      'Logo, animation et musique de Bob au démarrage, thème noir et blanc.',
      'Installeur qui met à jour une version déjà installée.',
    ],
  },
];
