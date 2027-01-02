# Validation manuelle de la version 1.9

La référence fonctionnelle est le commit `20d1c7b`. La version 1.9 conserve le même affichage et les mêmes comportements sur la Xiaomi de référence, à l’exception assumée de l’écran de démarrage (barre de chargement, logo supprimé). Aucun test automatisé ne pilote la TV : cette checklist est validée visuellement, à données réseau comparables.

## Démarrage et accueil

- Avec Internet, le voile noir reste présent jusqu’au premier artwork complet, puis l’artwork, le logo/titre, le dock et les commandes apparaissent ensemble.
- Au démarrage et en sortie de veille uniquement, le voile noir affiche la barre de chargement calquée sur la référence Apple : 178,5×6 dp ancrée à 58 dp du bord bas, centrée — piste gris #6C6C6C, remplissage #EBEBEB, extrémités arrondies. La barre progresse puis atteint 100 % et disparaît avec le voile ; aucun autre moment (retour depuis une app, rechargement) ne doit l’afficher.
- Sans Internet, le voile se retire après 1,5 seconde : le dock, les applications et les commandes restent utilisables sans artwork. Le slider apparaît automatiquement au retour de la connexion.
- Au démarrage de la TV, l'accueil revient souvent avant que le réseau soit validé : tant qu'aucune connexion n'a été vue depuis le lancement de l'accueil, le délai de repli est celui du cas en ligne (dix secondes) et il repart à l'arrivée du réseau. Le dock ne doit donc pas apparaître sur fond noir juste avant le premier artwork ; le repli borné reste inchangé dès qu'une connexion a déjà été vue.
- Si le réseau en ligne échoue avant la première frame, l’accueil devient utilisable au plus tard après dix secondes au lieu de rester bloqué sur noir.
- Le Wi-Fi/Ethernet et l’heure sont corrects ; l’égaliseur n’apparaît que pendant une lecture extérieure.

## Dock et grille

- Le zoom, les contours, les positions et les animations de focus sont identiques.
- Le passage dock → grille → dock conserve la bonne application et le même scroll.
- Un appui long déplace une tuile ; OK conserve l’ordre, Retour annule. L’ordre persiste après retour à l’accueil et redémarrage.
- Le lancement d’une application et le retour à l’accueil restaurent le focus attendu.

## Slider et bande-annonce

- Le défilement automatique, la pause au focus et la reprise du temps restant sont inchangés.
- En venant du dock, le dock sort vers le bas et les catégories/résumé sont correctement placés.
- Après un changement automatique dans la grille, le résumé apparaît toujours lors de la sélection du slider.
- Le résumé d’origine s’affiche si la traduction française n’arrive pas.
- La bande-annonce démarre après le même délai ; titre, catégories, résumé et dock disparaissent/reviennent ensemble.
- Retour ferme la bande-annonce sans casser le focus ni le diaporama.

## Panneaux et télécommande

- SET et INPUT ouvrent les bons panneaux sur l’accueil et au-dessus d’une application tierce.
- Le toggle croisé SET/INPUT reste identique, ainsi que la restauration du focus à la fermeture.
- Depuis une application tierce, INPUT puis Retour ferme le panneau **et** son overlay : l’application redevient immédiatement active, sans surface transparente résiduelle.
- Les bascules SET → INPUT et INPUT → SET, rapides ou non, ferment l’ancien panneau avant d’afficher le nouveau : aucune superposition, aucun ancien panneau résiduel et aucun vol de focus.
- Sur une TV sans entrée disponible, le message « Aucune source trouvée » s’affiche et l’overlay se ferme au lieu de laisser une surface transparente.
- Les autres services d’accessibilité déjà activés restent présents après un retour à l’accueil et une réinstallation.
- Les entrées HDMI/AV, la pastille bleue et le libellé débordant sont inchangés.
- Le centre de contrôle ouvre les mêmes pages système et internes.
- En mode standard, SET et INPUT conservent leur comportement. Le mode ADB optionnel ajoute la répétition native du volume sur la télécommande Bluetooth de référence.
- SET et INPUT conservent leur comportement pendant et après l’utilisation du volume.

## Mode ADB optionnel

- `input-bridge.sh start` ou `input-bridge.ps1 -Action start` compile si nécessaire puis affiche le mode actif ; `status` confirme le démon et `InputFilterEnabled: false`, avec `SourceKeyService` toujours lié.
- Les flèches, OK, Retour et Home répondent normalement via la télécommande virtuelle, sans changement de focus.
- Un appui simple Volume +/− change un cran ; un maintien répète nativement jusqu’au relâchement dans les deux sens.
- SET et INPUT ouvrent les bons panneaux sur l’accueil et au-dessus d’une application tierce, sans ouvrir les préférences Android natives.
- Les bascules SET → INPUT et INPUT → SET ferment l’ancien panneau avant d’ouvrir le nouveau ; le même bouton ferme son panneau.
- L’action d’alimentation du centre de contrôle reste disponible puisque le service d’accessibilité demeure lié.
- `stop` libère la télécommande et réactive le filtre normal. Après arrêt brutal du démon, la reprise automatique a lieu dans les six secondes.
- Après reboot, le démon reste arrêté tant que `start` n’est pas relancé : le fonctionnement standard reprend, sans panneau cassé ni télécommande bloquée.

## Économiseur

- Le cadran, la météo, les conditions (« Pluvieux », « Éclaircies », etc.) et les positions sont identiques.
- Le rétroéclairage descend à la valeur prévue puis revient à sa valeur antérieure à la sortie.
- Une coupure réseau laisse l’horloge fonctionnelle et affiche le même état d’indisponibilité.

## Mesures facultatives

Comparer `dumpsys meminfo com.tvdroid17` et `dumpsys gfxinfo com.tvdroid17` à la référence, sans capture d’écran. Toute différence visuelle ou fonctionnelle bloque la publication de la 1.9.
