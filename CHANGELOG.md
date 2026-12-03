# Changements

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
