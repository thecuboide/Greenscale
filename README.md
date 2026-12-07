# Greenscale

Filtre d'écran monochrome pour Android, style terminal des années 90.
Mode ambre, sans root :

1. niveaux de gris d'Android (correction des couleurs, monochromie) ;
2. Éclairage nocturne : Android l'applique après le gris (matrices composées par niveau croissant, 100 = nuit, 200 = gris), ce qui teinte l'image monochrome en ambre ;
3. calque d'accessibilité, appliqué avant le gris : luminosité, lueur des noirs, lignes de balayage.

Shizuku ne sert qu'une fois, pour accorder la permission WRITE_SECURE_SETTINGS.

Un vrai vert est impossible sans root : la matrice de l'Éclairage nocturne garde toujours le rouge à 100 %.

## Fonctions

- Curseurs : teinte (température), luminosité, lueur des noirs, lignes de balayage
- Réglages Éclairage nocturne de l'utilisateur restaurés à la désactivation
- Reste actif après un redémarrage
- Tuile Réglages rapides pour activer ou couper le filtre en un appui
- Interface rétro assortie au launcher

## Compilation (GitHub Actions)

Le workflow `.github/workflows/build.yml` compile l'APK à chaque envoi sur `main` et le publie dans l'onglet **Releases** du dépôt.

L'APK est signé avec une clé fixe (`app/greenscale.keystore.b64`, créée à la première compilation puis réutilisée), ce qui permet d'installer chaque nouvelle version par-dessus la précédente.

## Utilisation

1. Lance Shizuku (débogage sans fil).
2. Ouvre Greenscale → **Accorder la permission** (une seule fois).
3. **Activer le filtre**, puis ajuste les curseurs.
4. Ajoute la tuile « Greenscale » dans les Réglages rapides.

## Pourquoi pas une vraie matrice de couleur ?

La matrice SurfaceFlinger (`service call SurfaceFlinger 1015`) donnerait un vrai rendu phosphore, mais elle n'est accessible qu'au système ou avec le root : l'identité shell d'ADB/Shizuku est refusée (SecurityException).
