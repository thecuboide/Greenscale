# Greenscale

Filtre d'écran monochrome pour Android, style terminal des années 90.
L'app envoie une matrice de couleur à SurfaceFlinger (le compositeur d'Android, celui qu'utilise le mode niveaux de gris) avec les droits ADB fournis par Shizuku. Le root n'est pas nécessaire.

## Fonctions

- Teintes : vert launcher, vert phosphore P1, ambre P3, noir et blanc
- Réglage de la luminosité du blanc et de l'éclat des noirs, appliqué en direct
- Tuile Réglages rapides pour activer ou couper le filtre en un appui
- Interface rétro assortie au launcher

## Compilation (GitHub Actions)

Le workflow `.github/workflows/build.yml` compile l'APK à chaque envoi sur `main` et le publie dans l'onglet **Releases** du dépôt.

L'APK est signé avec une clé fixe (`app/greenscale.keystore.b64`, créée à la première compilation puis réutilisée), ce qui permet d'installer chaque nouvelle version par-dessus la précédente.

## Utilisation

1. Lance Shizuku (débogage sans fil).
2. Ouvre Greenscale → **Autoriser via Shizuku**.
3. Choisis une teinte → **Activer le filtre**.
4. Ajoute la tuile « Greenscale » dans les Réglages rapides.

Le filtre disparaît au redémarrage, car SurfaceFlinger ne le garde pas en mémoire. Relance alors Shizuku, puis touche la tuile.
L'Éclairage nocturne et les changements de mode d'écran remplacent la matrice : coupe l'Éclairage nocturne.

## Fonctionnement technique

Équivalent de la commande shell :

```
service call SurfaceFlinger 1015 i32 1 f m0 ... f m15
```

La matrice 4x4 est écrite en ordre colonne. Chaque pixel est converti en luminance (Rec. 709), puis multiplié par la couleur de la teinte. La 4e colonne ajoute un léger décalage pour que les noirs gardent la teinte.
