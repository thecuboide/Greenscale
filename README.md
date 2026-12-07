# Greenscale

Filtre d'écran rétro pour Android, style terminal des années 90, sans root.

1. Correction des couleurs d'Android (monochrome ou tritan/deutan/protan).
2. Éclairage nocturne : Android l'applique après la correction (matrices composées par niveau croissant, 100 = nuit, 200 = gris), ce qui teinte l'image en ambre.
3. Calques d'accessibilité, appliqués avant la couleur : luminosité, noirs, lignes, masque, vignettage, grain, bande, scintillement, allumage CRT.

Shizuku ne sert qu'une fois, pour accorder la permission WRITE_SECURE_SETTINGS.

## Fonctions

- Couleur : monochrome ou tritan/deutan/protan, teinte ambre réglable (Éclairage nocturne)
- Image : luminosité, lueur des noirs, lignes de balayage, masque de phosphore, vignettage, grain
- Animation : bande de balayage (vitesse, éclat, épaisseur), scintillement, allumage CRT
- Profils enregistrables, tuile « Profil » pour passer au suivant
- Exceptions par app : couleurs normales dans les apps choisies, effets conservés
- Lignes et masque décalés d'un pixel toutes les 15 s (usure uniforme)
- Reste actif après un redémarrage ; tuile marche/arrêt

## Compilation (GitHub Actions)

Le workflow `.github/workflows/build.yml` compile l'APK à chaque envoi sur `main` et le publie dans l'onglet **Releases** du dépôt.

L'APK est signé avec une clé fixe (`app/greenscale.keystore.b64`, créée à la première compilation puis réutilisée), ce qui permet d'installer chaque nouvelle version par-dessus la précédente.

## Utilisation

1. Lance Shizuku (débogage sans fil).
2. Ouvre Greenscale → **Accorder la permission** (une seule fois).
3. **Activer le filtre**, puis choisis un profil ou ajuste les curseurs.
4. Ajoute les tuiles « Greenscale » et « Profil » dans les Réglages rapides.

## Pourquoi pas un vrai vert ?

La matrice SurfaceFlinger (`service call SurfaceFlinger 1015`) donnerait un vrai rendu phosphore, mais elle n'est accessible qu'au système ou avec le root : l'identité shell d'ADB/Shizuku est refusée (SecurityException). L'Éclairage nocturne, lui, garde toujours le rouge à 100 % : il ne peut produire que de l'ambre.
