# Changements

## tvDroid 17 — 1.8

Corrections du démarrage sans connexion et de l’appui long sur le volume.

- Hors ligne, le voile noir disparaît après 1,5 seconde pour laisser le dock, les applications et les commandes utilisables sans artwork.
- Avec Internet, la révélation reste synchronisée avec la première frame complète ; un échec réseau ne peut plus bloquer l’accueil indéfiniment.
- Le slider se charge automatiquement au retour de la connexion.
- Un mode ADB optionnel restaure le maintien natif de Volume +/− tout en conservant SET/INPUT : une télécommande virtuelle identique réinjecte les touches ordinaires et seules SET/INPUT sont consommées avant Android. Scripts Linux/macOS et PowerShell de build, démarrage, arrêt et statut.
- `ShellKeyBridge` est protégé par `INJECT_EVENTS`, conserve le service d’accessibilité lié pour l’action d’alimentation et réactive automatiquement le filtre normal si le démon ADB s’arrête.
- Montée de l’outillage : AGP 8.13.2 et Gradle 8.13, toujours avec JDK 17.

## tvDroid 17 — 1.7

Cas limites d’overlay, concurrence et durée maximale des requêtes, sans changement visuel attendu.

- Une ancienne animation de fermeture INPUT ne peut plus fermer un panneau INPUT rouvert rapidement après SET.
- Les bascules SET/INPUT ferment désormais l’ancien panneau immédiatement avant d’ouvrir le nouveau, sur l’accueil et en overlay : les deux panneaux ne se superposent jamais, même sans navigation rapide.
- La branche « aucune entrée disponible » prévient l’hôte et ferme l’overlay transparent après le toast.
- Un rechargement synchrone déclenché par une notification de package invalide les anciens workers, empêchant le retour d’une application supprimée.
- Les entrées TMDB `person` et autres types non pris en charge sont ignorées au lieu d’être recherchées comme des films.
- Les formes courte et complète du composant `SourceKeyService` sont dédupliquées sans toucher aux autres services d’accessibilité.
- Un watchdog daemon partagé ferme les connexions TMDB à l’échéance absolue, y compris pendant la réception des en-têtes HTTP.
- 39 tests JVM, dont les scénarios de réponse et d’en-têtes envoyés lentement.

## tvDroid 17 — 1.6

Fiabilité réseau, accessibilité et cycle de vie, sans changement visuel hors du démarrage sans artwork.

- Le rebinding de SET/INPUT conserve les autres services d’accessibilité activés au lieu de les remplacer, dans l’application et les deux scripts d’installation.
- Retour depuis le panneau INPUT d’une application tierce ferme également son overlay transparent.
- Les erreurs et annulations de recherche de bande-annonce ne sont plus mises en cache comme une absence définitive ; une réponse TMDB confirmant l’absence reste mémorisée.
- Une panne de l’endpoint des traductions n’est plus enregistrée comme une absence de résumé français ; le cache est versionné pour retenter les anciennes erreurs.
- Les lectures TMDB ont une échéance globale par tentative et les annulations de `Future.get()` arrêtent correctement le chargement des tendances.
- Les séries utilisent le champ TMDB `name`, avec leurs replis, et les genres TV propres à TMDB sont traduits.
- Une notification de package arrivée pendant un rechargement n’est plus effacée par l’application d’un snapshot plus ancien.
- Le voile de démarrage ne disparaît plus après un délai fixe : il attend la première frame complète, y compris hors ligne.
- 36 tests JVM couvrent les nouvelles règles et les comportements existants.

## tvDroid 17 — 1.5

Correction de cycle de vie, sans changement visuel ou fonctionnel attendu.

- Le pool de cinq threads des tendances TMDB est arrêté avec le diaporama lorsque l’activité est détruite, évitant son accumulation après une recréation du launcher sous pression mémoire.
- Une simple pause continue d’annuler les requêtes sans détruire le pool : la reprise reste identique.
- La destruction de la barre d’état retire aussi explicitement le rafraîchissement Wi-Fi différé.

## tvDroid 17 — 1.4

Maintenance de compatibilité et de déploiement, sans changement visuel sur la TV de référence.

- Lecture du SSID : utilisation de `NEARBY_WIFI_DEVICES` sur Android 13 et supérieur, en conservant `ACCESS_FINE_LOCATION` d’Android 10 à 12.
- Les scripts copient le jeton TMDB avant le premier démarrage du launcher, pour que les fonctions TMDB soient disponibles immédiatement après une nouvelle installation.
- Test JVM ajouté pour le choix de la permission Wi-Fi selon la version Android.

## tvDroid 17 — 1.3

Robustesse et maintenabilité, sans changement fonctionnel ni visuel attendu.

- Tous les libellés des pages de réglages sont externalisés dans les ressources, y compris les valeurs formatées dynamiquement.
- Le préfixe des entrées HDMI est également une ressource.
- La sélection des bandes-annonces est isolée et couverte par des tests : priorité au français et à la VF, langue d’origine, filtres et égalités.
- Les textes affichés, la navigation et les comportements de la 1.2 restent inchangés.

## tvDroid 17 — 1.2

Refactorisation sans changement fonctionnel ni visuel attendu.

- `MainActivity` réduite de 1 305 à moins de 750 lignes : contrôleurs dédiés pour la barre d’état, les bandes-annonces, les détails artwork et le scroll dock/grille.
- Client HTTP TMDB mutualisé pour les tendances, résumés français et bandes-annonces, avec les mêmes délais, limites, retry et annulations.
- Tests HTTP locaux ajoutés, sans TV ni service externe.
- Nettoyage de code mort et de ressources inutilisées ; lint ajouté à la CI.
- Aucune modification des layouts, dimensions, images, durées d’animation ou règles de navigation.

## tvDroid 17 — 1.1

Version de stabilisation : l’affichage et les comportements de la V1 sur la TV de référence sont conservés.

- Builds vérifiés sur Linux et Windows avec JDK 17, AGP 8.5.2 et Gradle 8.7.
- CI GitHub Actions sur Ubuntu et Windows : tests JVM et APK debug/release, sans accès à une TV.
- Suppression complète de l’ancienne suite d’instrumentation TV et des références de lecture externe restantes.
- Installation sécurisée : le Home et le launcher stock ne sont modifiés qu’après confirmation de l’installation et du service SET/INPUT.
- Désactivation du launcher stock désormais explicite et facultative.
- Scripts locaux de signature release, sans secret dans le dépôt.
- Conditions météo et principaux libellés d’état externalisés dans les ressources, avec les mêmes textes.
- Validité de la météo calculée dans le fuseau configuré.
- Protections contre une permission d’accessibilité absente et un service de tuner non résolu.

## tvDroid 17 — 1.0.0

- Première version identifiée tvDroid 17, basée sur le launcher personnalisé validé sur Xiaomi Mi TV / Android TV 10.
- Ville météo configurable sans localisation automatique.
- Ville, conditions météo et températures minimales/maximales en gras dans l’économiseur.
- Documentation de configuration, de compilation, de déploiement et de retour au launcher constructeur.
