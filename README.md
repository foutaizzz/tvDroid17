# tvDroid 17

Launcher pour téléviseurs Android TV, construit à partir de l’expérience validée sur une Xiaomi Mi TV sous Android TV 10. La version 1.9 conserve l’interface et les fonctions de la V1 : dock et grille, diaporama de films/séries, panneaux de contrôle et de sources, service des touches SET/INPUT, réglages personnalisés et économiseur d’écran avec baisse réelle du rétroéclairage sur le firmware Xiaomi testé.

> **Compatibilité :** le projet vise Android 8 (API 26) et supérieur, mais les panneaux système, le rétroéclairage et les touches de télécommande dépendent du fabricant. SET/INPUT et `picture_backlight` ont été intégrés pour le firmware Xiaomi testé ; leur prise en charge n’est pas garantie sur toutes les TV.

## Ce que fait l’application

- Affiche les applications Android TV dans une grille, avec un dock ordonné et déplaçable. Les listes de favoris et d’applications masquées se règlent dans `app/src/main/res/values/config.xml`.
- Charge un slider de films et de séries. La liste du jour est celle des titres tendance de TMDB (films et séries mélangés, comme la ligne « Hot Right Now » des applications de streaming) ; sans jeton TMDB, le catalogue Cinemeta prend le relais. Le premier visuel, son logo ou son titre de remplacement, le dock et les commandes ne sont révélés ensemble qu’une fois le premier slide prêt.
- Affiche le résumé et les catégories du contenu sélectionné, en français lorsque TMDB propose une traduction, sinon dans la langue d’origine. La bande-annonce YouTube démarre après quelques secondes de lecture sur l’affiche et reprend l’écran ; le titre, les catégories, le résumé et le dock s’effacent alors ensemble.
- Ouvre un centre de contrôle, les entrées TV disponibles et des pages de réglages visuellement intégrées. Les actions système non accessibles à une application ordinaire sont déléguées aux panneaux Android.
- Reçoit SET/INPUT via un service d’accessibilité, lorsque le firmware et les réglages de la TV le permettent. Le script d’installation active ce service et sélectionne le launcher comme écran d’accueil.
- Utilise `SourceKeyService` pour SET/INPUT dans le fonctionnement standard. Sur la Xiaomi de référence, un **mode ADB optionnel** crée une télécommande virtuelle afin de conserver SET/INPUT tout en restaurant la répétition native du volume pendant un appui long.
- Fournit un économiseur d’écran noir avec horloge rouge et météo Open-Meteo. La ville est définie manuellement ; aucune géolocalisation n’est utilisée. Sur la Xiaomi de référence, l’économiseur règle `picture_backlight` à 1 puis restaure la valeur précédente à sa fermeture. Cette intégration fabricant demande `WRITE_SECURE_SETTINGS`, accordée par ADB lors de l’installation.
- Peut afficher les bandes-annonces YouTube et les résumés français si un jeton de lecture TMDB est fourni. Le jeton est stocké hors du dépôt et copié sur l’appareil au déploiement ; il n’est pas inclus dans l’APK.
- Signale dans la barre d’état qu’un son joue en arrière plan (Spotify, SoundCloud, un média) : un petit égaliseur animé apparaît à gauche de l’heure. C’est une simple information, ni cliquable ni focalisable ; il disparaît quand la lecture s’arrête.

## Captures d’écran

| Accueil + dock | Diaporama (slider) | Grille d’applications |
|---|---|---|
| ![Accueil](docs/screenshots/accueil.png) | ![Slider](docs/screenshots/slider.png) | ![Grille](docs/screenshots/grille.png) |

| Centre de contrôle | Entrées TV | Préférences |
|---|---|---|
| ![Centre de contrôle](docs/screenshots/centre-de-controle.png) | ![Entrées](docs/screenshots/entrees.png) | ![Préférences](docs/screenshots/preferences.png) |

| Économiseur d’écran |
|---|
| ![Économiseur](docs/screenshots/economiseur-ecran.png) |

## Installer une version publiée

Les APK publiés seront attachés aux versions GitHub dans **Releases**. Sur la TV, autorisez le débogage réseau dans les options développeur et récupérez son adresse IP. Depuis un ordinateur du même réseau, installez Android Platform Tools, puis :

> **⚠️ Changement de clé de signature à partir de la 1.9.** La clé de release d’origine ayant été perdue, la 1.9 est signée avec une nouvelle clé : Android refuse la mise à jour par-dessus une installation ≤ 1.8. Désinstallez d’abord l’ancienne version (`adb uninstall com.tvdroid17`), puis réinstallez. Le dock, la ville météo, le nombre de colonnes et les applications masquées (réglages du paquet) sont conservés ; l’ordre personnalisé des tuiles, les caches et le jeton TMDB déposé sur la TV sont réinitialisés — recolpiez le jeton si besoin.

```sh
adb connect ADRESSE_IP_DE_LA_TV:5555
adb uninstall com.tvdroid17   # uniquement pour les installations ≤ 1.8
adb install -r tvDroid17-v1.9.apk
adb shell cmd package set-home-activity --user 0 com.tvdroid17/.MainActivity
```

`adb install -r` installe l’application, mais n’accorde pas à lui seul l’accès nécessaire au rétroéclairage ni le service SET/INPUT. Pour activer les intégrations de la TV Xiaomi de référence, construisez et déployez avec le script de la section suivante. Les commandes de retour au launcher d’origine sont plus bas.

## Construire et déployer (Linux/macOS ou Windows)

Prérequis : [JDK 17+](https://adoptium.net/), [Android Studio / Android SDK](https://developer.android.com/studio), Android Platform Tools, Python 3 et ADB autorisé par la TV. Clonez le dépôt GitHub, puis ouvrez un terminal à sa racine :

```sh
git clone https://github.com/foutaizzz/tvDroid17.git
cd tvDroid17
```

```sh
python3 -m venv tools/venv
tools/venv/bin/pip install -r tools/requirements.txt
TV_HOST=ADRESSE_IP_DE_LA_TV ./build-and-install.sh
```

Sous Windows PowerShell :

```powershell
python -m venv tools\venv
tools\venv\Scripts\pip.exe install -r tools\requirements.txt
.\build-and-install.ps1 -TvHost ADRESSE_IP_DE_LA_TV
```

Au premier déploiement, acceptez l’autorisation de débogage sur l’écran de la TV et cochez « Toujours autoriser ». Le script compile l’APK, l’installe, accorde les droits nécessaires, vérifie SET/INPUT et choisit tvDroid 17 comme accueil. Il interrompt la séquence avant tout changement de Home si l’installation ou le service d’accessibilité échoue.

Le launcher d’origine reste activé par défaut. Pour le désactiver explicitement après avoir vérifié son nom de paquet :

```sh
DISABLE_STOCK_LAUNCHER=1 STOCK_LAUNCHER=com.google.android.tvlauncher TV_HOST=ADRESSE_IP_DE_LA_TV ./build-and-install.sh
```

Sous PowerShell, ajoutez `-DisableStockLauncher` à `build-and-install.ps1`. Cette étape propre à la configuration Xiaomi de référence est facultative et réversible.

La clé ADB propre à votre ordinateur est conservée dans `~/.config/tvdroid17/adbkey/`, hors du dépôt. Le répertoire peut être déplacé avec la variable `TV_ADB_KEY_DIR`.

Le jeton TMDB est facultatif. Placez-le sur votre ordinateur dans `~/.config/tvdroid17/tmdb-token` (une ligne), ou définissez `TMDB_TOKEN_FILE`. Sans jeton, le launcher fonctionne mais les fonctions TMDB associées restent indisponibles.

## Mode ADB optionnel : volume natif avec SET/INPUT

Sur la Xiaomi / Android TV 10 de référence, le filtre d’accessibilité utilisé pour SET/INPUT empêche la répétition native du volume. Le mode ADB optionnel la contourne sans modifier les panneaux : une télécommande virtuelle identique reçoit toutes les touches, seules SET/INPUT sont consommées avant Android, et Volume +/− suit son traitement natif.

Après avoir installé l’APK contenant `ShellKeyBridge` :

```sh
TV_HOST=ADRESSE_IP_DE_LA_TV ./tools/input-bridge/input-bridge.sh start
```

Sous Windows PowerShell :

```powershell
.\tools\input-bridge\input-bridge.ps1 -Action start -TvHost ADRESSE_IP_DE_LA_TV
```

Le NDK Android est demandé uniquement à la première compilation du démon. Les commandes `stop` et `status` arrêtent le mode ou vérifient son état. À l’arrêt, la télécommande physique est libérée et le service normal est réactivé.

**Le démon doit être relancé après chaque redémarrage de la TV.** Sans lui, le fonctionnement standard reprend : SET/INPUT restent disponibles via `SourceKeyService`, mais la limitation du volume revient sur ce firmware. Le mode prend en charge la télécommande Bluetooth `Xiaomi RC Consumer Control` de référence ; il n’est pas annoncé comme universel.

Voir [`tools/input-bridge/README.md`](tools/input-bridge/README.md) pour la compilation, la sécurité, le dépannage et toutes les commandes.

## Vérifier et signer une release

Les tests JVM et les builds ne nécessitent aucune TV :

```sh
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

La même vérification tourne sur Ubuntu et Windows dans GitHub Actions. L’ancienne suite d’instrumentation qui pilotait la TV a été supprimée ; la validation visuelle suit [`docs/VALIDATION.md`](docs/VALIDATION.md).

Pour produire localement l’APK signé, conservez le keystore hors du dépôt (par défaut `~/.config/tvdroid17/release.keystore`, alias `tvdroid17`) et renseignez les mots de passe uniquement pour la session :

```sh
export TVDROID17_STOREPASS='MOT_DE_PASSE'
export TVDROID17_KEYPASS='MOT_DE_PASSE_CLE' # facultatif si identique au précédent
./sign-release.sh
```

Sous PowerShell, utilisez `$env:TVDROID17_STOREPASS`, éventuellement `$env:TVDROID17_KEYPASS`, puis `.\sign-release.ps1`. Les chemins et l’alias peuvent être remplacés avec `TVDROID17_KEYSTORE` et `TVDROID17_KEY_ALIAS`. Le script vérifie la signature et produit `app/build/outputs/apk/release/tvDroid17-v1.9.apk` ; il ne publie rien et ne contacte pas la TV. Pour le tag, la Release GitHub et les contrôles associés, suivez [`docs/RELEASE.md`](docs/RELEASE.md).

## Personnaliser pour sa TV

Toutes les valeurs du profil de compilation sont regroupées dans `app/src/main/res/values/config.xml` :

- `dock_apps` : paquets du dock, dans l’ordre souhaité. Les paquets absents sont ignorés.
- `hidden_apps` : paquets à masquer de la grille. Ce sont des identifiants Android, pas les noms visibles des applications. Ne reprenez pas ceux de Xiaomi sur une autre marque sans les avoir vérifiés.
- `columns` : nombre de colonnes de la grille.
- `live_tv_package` : paquet de l’application TV du fabricant si une entrée particulière doit être ciblée.
- `weather_city`, `weather_latitude`, `weather_longitude`, `weather_timezone` : emplacement fixe de l’économiseur. Remplacez les quatre valeurs ensemble. Les coordonnées peuvent être trouvées dans une carte en ligne ; aucune permission de localisation n’est demandée. Les prévisions mises en cache restent utilisables deux heures maximum et uniquement pour le jour local de leur date : à minuit heure locale, elles sont rafraîchies même si elles sont récentes, car les maximales et minimales quotidiennes changent chaque jour.

Après une modification de `config.xml`, reconstruisez et redéployez l’APK. Le profil par défaut du dépôt conserve le dock utilisé pour la V1 de référence ; adaptez les paquets à vos propres applications. La grille détecte automatiquement les apps exposées par `LEANBACK_LAUNCHER` ou `LAUNCHER`.

Aucune application de lecture n’est appelée par le launcher : le contenu affiché reste une vitrine. Pour ouvrir un film dans une application de streaming, il faut encore passer par cette application.

## Revenir au launcher d’origine

Sur le modèle Google TV de référence :

```sh
adb shell cmd package set-home-activity --user 0 com.google.android.tvlauncher
adb shell pm enable-user --user 0 com.google.android.tvlauncher
```

Si le paquet du launcher d’origine diffère, remplacez-le par celui relevé sur la TV. La désinstallation de tvDroid 17 ne réactive pas nécessairement un launcher précédemment désactivé.

## Aide par une IA

Les règles destinées aux assistants de programmation sont dans [`AGENTS.md`](AGENTS.md). Elles décrivent l’architecture, les réglages personnalisables, les contraintes de la télécommande et les limites propres au firmware. Commencez par demander à l’assistant de lire ce fichier et le README, puis donnez-lui le modèle de la TV, sa version Android et le changement précis souhaité. N’envoyez jamais de jeton TMDB, de clé ADB ou de données de compte dans un prompt ou dans Git.

## Dépôt et licences

Application Android : `app/`. Scripts ADB : `tools/`. Listes de désactivation optionnelles et propres à certains modèles : `debloat/`. Ces listes n’interviennent pas dans l’installation du launcher et ne sont pas appliquées par le script principal.

Le code est publié sous MIT (voir `LICENSE`). La police Outfit incluse conserve sa licence SIL OFL dans `FONT-LICENSE-OFL.txt`. Les métadonnées de catalogue viennent de Cinemeta ; les informations météo proviennent d’Open-Meteo. Les marques et applications tierces restent la propriété de leurs éditeurs.
