# Publier une version de tvDroid 17

Cette procédure s’applique aux versions 1.x, dont le rendu et les comportements doivent rester identiques sur la TV de référence. Elle ne nécessite aucun secret dans Git ni dans la CI.

## 1. Figer le commit validé

- Mettre à jour `versionCode` et `versionName` dans `app/build.gradle`.
- Mettre à jour `README.md`, `CHANGELOG.md` et `docs/VALIDATION.md` avec le même numéro.
- Vérifier que le diff ne contient aucun jeton TMDB, mot de passe, keystore, clé ADB ou adresse IP.
- Exécuter localement :

```sh
./gradlew clean testDebugUnitTest assembleDebug assembleRelease lintDebug
```

- Installer l’APK signé et faire valider [`docs/VALIDATION.md`](VALIDATION.md) sur la TV. Une installation manuelle (`adb install -r`) ne reproduit pas les grants du script d’installation : les réaccorder, sinon la barre d’état affiche un toast au lieu du SSID et les touches SET/INPUT restent muettes (sans `WRITE_SECURE_SETTINGS`, l’app ne peut pas se re-lier aux services d’accessibilité après un redémarrage) :

  ```sh
  adb shell pm grant com.tvdroid17 android.permission.WRITE_SECURE_SETTINGS
  adb shell pm grant com.tvdroid17 android.permission.ACCESS_FINE_LOCATION
  adb shell pm grant com.tvdroid17 android.permission.ACCESS_COARSE_LOCATION
  adb shell settings put secure enabled_accessibility_services com.tvdroid17/com.tvdroid17.SourceKeyService
  adb shell settings put secure accessibility_enabled 1
  ```

  (`NEARBY_WIFI_DEVICES` n’existe qu’à partir d’Android 13 ; il est ignoré avec une erreur sans conséquence sur les versions antérieures.)

- Committer ce résultat et pousser `main`. Ne pas inclure `app/build/`, le keystore ou les fichiers de mots de passe.

## 2. Vérifier la CI

Dans **GitHub → Actions → Build**, vérifier que les deux jobs `linux` et `windows` sont verts sur le commit candidat. Une release ne doit pas être créée sur un simple succès local ni sur une CI encore en cours.

## 3. Produire et contrôler l’APK signé

Le keystore et son mot de passe restent dans `~/.config/tvdroid17/`, hors du dépôt. La clé d’origine a été perdue (disque effacé) ; la clé `tvdroid17` actuelle a été générée le 2027-01-02 (SHA-256 `79:AB:E4:62:7A:CB:3B:7B:45:61:0F:52:2A:0A:7A:31:03:E9:86:EF:23:0D:21:FD:59:99:EC:C9:81:66:D2:F8`), son mot de passe étant sauvegardé dans `release-storepass.txt` à côté d’elle. Toute version signée avec cette clé est incompatible avec les ≤ 1.8 : une désinstallation préalable est obligatoire. Utiliser :

```sh
./sign-release.sh
```

Le script reconstruit la release, signe l’APK et vérifie la signature. Pour la 1.9, le fichier attendu est :

```text
app/build/outputs/apk/release/tvDroid17-v1.9.apk
```

Ne pas signer un APK issu d’un autre commit que celui validé sur la TV. En cas de doute, repartir du commit candidat propre et refaire build, signature et vérification.

## 4. Créer le tag et la Release GitHub

- Créer un **nouveau tag** correspondant exactement à la version, par exemple `v1.9`, sur le commit validé.
- Ne jamais déplacer `v1.0.0` ni un autre tag déjà publié.
- Créer une Release GitHub avec :
  - **Tag** : `v1.9` ;
  - **Titre** : `tvDroid 17 v1.9` ;
  - **Description** : la section correspondante de `CHANGELOG.md` ;
  - **Asset** : `tvDroid17-v1.9.apk`.
- Laisser la release en **draft** tant que l’asset et les notes n’ont pas été relus, puis la publier explicitement.

Les versions 1.1 et 1.2 ont servi d’étapes de validation. Il n’est pas nécessaire de créer rétroactivement leurs releases si seule la dernière version stable est proposée au téléchargement.

## 5. Vérifier après publication

- Ouvrir la Release depuis un navigateur et vérifier le nom exact de l’APK.
- Télécharger l’asset et comparer son SHA-256 avec le fichier local :

```sh
sha256sum app/build/outputs/apk/release/tvDroid17-v1.9.apk
```

- Vérifier que les commandes d’installation du README correspondent à cette version.
- Ne jamais joindre le keystore, le mot de passe du keystore (fichier ou variable contenant TVDROID17_STOREPASS/KEYPASS), le jeton TMDB ou une clé ADB à une release.
