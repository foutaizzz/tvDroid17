# Mode ADB : volume natif avec SET/INPUT

Ce mode optionnel corrige le conflit constaté sur la Xiaomi Mi TV / Android TV 10 de référence : le filtre d’accessibilité nécessaire à SET/INPUT empêche Android de générer la répétition native du volume.

Il ne change ni l’affichage ni les panneaux du launcher. L’installation normale de tvDroid ne le démarre pas.

## Prérequis et limite de compatibilité

- tvDroid 17 version 1.8 contenant `ShellKeyBridge` doit être installé.
- La télécommande prise en charge est celle exposée par Linux comme **Xiaomi RC Consumer Control**. Le démon vérifie ce nom avant toute interception.
- Le récepteur IR et les boutons physiques de la TV ne sont pas réservés par ce démon. Leur routage reste celui du firmware.
- ADB doit être autorisé sur la TV. Le NDK Android est nécessaire uniquement pour compiler le démon, pas pour compiler l’APK.
- Aucun root n’est requis sur le firmware de référence. Ce fonctionnement dépend des autorisations Linux/SELinux de cette TV et n’est pas annoncé comme universel.

## Démarrer

Sous Linux/macOS :

```sh
TV_HOST=ADRESSE_IP_DE_LA_TV ./tools/input-bridge/input-bridge.sh start
```

Sous Windows PowerShell :

```powershell
.\tools\input-bridge\input-bridge.ps1 -Action start -TvHost ADRESSE_IP_DE_LA_TV
```

Le premier démarrage compile `native-input-bridge.c` pour ARM 32 bits / API 26, puis copie le binaire dans `/data/local/tmp` sur la TV. Les suivants réutilisent ce binaire tant que le source n’a pas changé.

Le script recherche le NDK dans `ANDROID_NDK_HOME`, `ANDROID_NDK_ROOT`, puis dans le répertoire `ndk` du SDK Android. Il est aussi possible de le préciser :

```sh
ANDROID_NDK_HOME=/chemin/du/ndk TV_HOST=ADRESSE_IP_DE_LA_TV ./tools/input-bridge/input-bridge.sh start
```

Sous PowerShell, utiliser le paramètre `-Ndk 'C:\chemin\du\ndk'`.

Pour compiler sans contacter la TV :

```sh
./tools/input-bridge/input-bridge.sh build
```

## Arrêter et vérifier

```sh
TV_HOST=ADRESSE_IP_DE_LA_TV ./tools/input-bridge/input-bridge.sh stop
TV_HOST=ADRESSE_IP_DE_LA_TV ./tools/input-bridge/input-bridge.sh status
```

Sous PowerShell, remplacer `start` par `-Action stop` ou `-Action status` avec le même paramètre `-TvHost`.

`status` indique si le démon est actif et affiche l’état courant du filtre d’entrée Android. En mode ADB, `InputFilterEnabled: false` est attendu alors que `SourceKeyService` reste lié.

## Fonctionnement et sécurité

1. Le démon ouvre la télécommande physique en lecture seule et crée avec `uinput` une télécommande virtuelle portant les mêmes nom, identifiants et capacités.
2. `EVIOCGRAB` réserve temporairement la télécommande physique. Tous les événements sont réinjectés sans modification dans le périphérique virtuel, **sauf SET et INPUT**.
3. SET et INPUT sont envoyés à `ShellKeyBridge` par un broadcast explicite. Le récepteur est protégé par `android.permission.INJECT_EVENTS` : le shell et le système peuvent l’appeler, pas une application ordinaire. `RemoteControlsActivity` reste non exportée.
4. Le démon ne modifie jamais le volume. Les événements Volume sont réinjectés et Android produit sa répétition native.
5. Une pulsation toutes les deux secondes maintient le filtre d’accessibilité désactivé sans délier `SourceKeyService`. L’action d’alimentation de ce service reste ainsi disponible.
6. À l’arrêt, le démon libère le verrou, détruit le périphérique virtuel et réactive le filtre normal. Sans pulsation pendant six secondes, l’application réactive aussi le filtre elle-même. La fermeture des descripteurs par le noyau libère la télécommande même si le démon est tué brutalement.

Le démon n’utilise pas Internet et ne modifie pas la liste des services d’accessibilité activés.

## Après un redémarrage ou une déconnexion

Le démon **ne démarre pas automatiquement après un reboot**. Il faut relancer la commande `start`. Sans lui, tvDroid revient au fonctionnement standard : SET/INPUT passent par `SourceKeyService`, mais la limitation du maintien du volume réapparaît sur ce firmware.

Si la télécommande Bluetooth est déconnectée, le démon s’arrête afin de libérer proprement le périphérique. Relancer `start` après sa reconnexion.

En cas de doute, exécuter `stop`, puis `status`. Le journal temporaire peut être consulté sans capture d’écran :

```sh
adb shell cat /data/local/tmp/tvdroid17-input-bridge.log
```

Les fichiers de compilation locaux sous `tools/input-bridge/build/` sont ignorés par Git. Aucun jeton, mot de passe, identifiant de compte ou clé ADB n’est inclus dans ce mode.
