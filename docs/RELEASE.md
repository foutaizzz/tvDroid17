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

- Installer l’APK signé et faire valider [`docs/VALIDATION.md`](VALIDATION.md) sur la TV.
- Committer ce résultat et pousser `main`. Ne pas inclure `app/build/`, le keystore ou les fichiers de mots de passe.

## 2. Vérifier la CI

Dans **GitHub → Actions → Build**, vérifier que les deux jobs `linux` et `windows` sont verts sur le commit candidat. Une release ne doit pas être créée sur un simple succès local ni sur une CI encore en cours.

## 3. Produire et contrôler l’APK signé

Le keystore et son mot de passe restent dans `~/.config/tvdroid17/`, hors du dépôt. Utiliser :

```sh
./sign-release.sh
```

Le script reconstruit la release, signe l’APK et vérifie la signature. Pour la 1.8, le fichier attendu est :

```text
app/build/outputs/apk/release/tvDroid17-v1.8.apk
```

Ne pas signer un APK issu d’un autre commit que celui validé sur la TV. En cas de doute, repartir du commit candidat propre et refaire build, signature et vérification.

## 4. Créer le tag et la Release GitHub

- Créer un **nouveau tag** correspondant exactement à la version, par exemple `v1.8`, sur le commit validé.
- Ne jamais déplacer `v1.0.0` ni un autre tag déjà publié.
- Créer une Release GitHub avec :
  - **Tag** : `v1.8` ;
  - **Titre** : `tvDroid 17 v1.8` ;
  - **Description** : la section correspondante de `CHANGELOG.md` ;
  - **Asset** : `tvDroid17-v1.8.apk`.
- Laisser la release en **draft** tant que l’asset et les notes n’ont pas été relus, puis la publier explicitement.

Les versions 1.1 et 1.2 ont servi d’étapes de validation. Il n’est pas nécessaire de créer rétroactivement leurs releases si seule la dernière version stable est proposée au téléchargement.

## 5. Vérifier après publication

- Ouvrir la Release depuis un navigateur et vérifier le nom exact de l’APK.
- Télécharger l’asset et comparer son SHA-256 avec le fichier local :

```sh
sha256sum app/build/outputs/apk/release/tvDroid17-v1.8.apk
```

- Vérifier que les commandes d’installation du README correspondent à cette version.
- Ne jamais joindre le keystore, le mot de passe du keystore (fichier ou variable contenant TVDROID17_STOREPASS/KEYPASS), le jeton TMDB ou une clé ADB à une release.
