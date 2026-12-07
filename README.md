# Greenscale

Filtre d'écran monochrome pour Android, style terminal des années 90.
Sans root : l'app active le mode niveaux de gris d'Android, puis pose par-dessus tout l'écran un voile coloré semi-transparent (service d'accessibilité). Shizuku ne sert qu'une fois, pour accorder la permission WRITE_SECURE_SETTINGS.

## Fonctions

- Teintes : vert launcher, vert phosphore P1, ambre P3
- Réglage de l'intensité du voile, appliqué en direct
- Reste actif après un redémarrage
- Tuile Réglages rapides pour activer ou couper le filtre en un appui
- Interface rétro assortie au launcher

## Compilation (GitHub Actions)

Le workflow `.github/workflows/build.yml` compile l'APK à chaque envoi sur `main` et le publie dans l'onglet **Releases** du dépôt.

L'APK est signé avec une clé fixe (`app/greenscale.keystore.b64`, créée à la première compilation puis réutilisée), ce qui permet d'installer chaque nouvelle version par-dessus la précédente.

## Utilisation

1. Lance Shizuku (débogage sans fil).
2. Ouvre Greenscale → **Accorder la permission** (une seule fois).
3. Choisis une teinte → **Activer le filtre**.
4. Ajoute la tuile « Greenscale » dans les Réglages rapides.

## Pourquoi pas une vraie matrice de couleur ?

La matrice SurfaceFlinger (`service call SurfaceFlinger 1015`) donnerait un vrai rendu phosphore, mais elle n'est accessible qu'au système ou avec le root : l'identité shell d'ADB/Shizuku est refusée (SecurityException).
