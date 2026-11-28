# Coinche Coach

Prototype Android d’aide à la coinche. Il suit une donne et explique les règles de jeu à partir de la main connue.

## Suivre une donne

1. Dans **Donne**, indiquez le premier joueur, le sens de jeu, le contrat, le preneur et la hauteur de l’enchère. Avec un contrat renseigné, le gagnant de chaque pli ouvre le suivant.
2. Dans **Cartes**, saisissez vos huit cartes avant de commencer pour recevoir des conseils à votre tour. Vous pouvez aussi utiliser l’application sans renseigner la main pour suivre les cartes tombées.
3. Dans **Table**, activez la caméra arrière et placez le téléphone face à la zone de pose. Présentez le coin de chaque nouvelle carte dans le repère, avec la valeur au-dessus du symbole. Attendez la confirmation avant de poser la suivante. L’historique conserve les cartes déjà lues quand elles sont recouvertes.
4. Pour corriger une lecture, utilisez **Annuler la dernière**, puis cadrez de nouveau la carte ou utilisez **Saisir une carte**. Après une annulation, retirez brièvement la carte du repère avant de la présenter à nouveau.
5. **Cartes** indique les cartes non jouées dans les quatre couleurs, y compris celles que vous avez encore en main.

La V1 analyse l’index visible d’une carte à la fois, avec plusieurs images concordantes. Elle accepte les index courants à deux symboles et les figures françaises (V, D, R) ou internationales (J, Q, K). Une carte recouverte avant la lecture, un index de travers ou un paquet dont les indices sont très stylisés peuvent nécessiter la saisie manuelle. Le joueur est attribué selon l’ordre de jeu, qui suppose que toutes les cartes ont été enregistrées dans le bon ordre.

Le conseil classe les cartes de la main selon les obligations de fournir, monter, couper et surcouper, y compris à tout atout et à sans atout. La recommandation applique une stratégie simple sur le pli en cours. Cette version prévoit la saisie manuelle de la main et conserve la donne en cours localement. Les images de la caméra sont analysées sur le téléphone.

## Compiler

Android 8.0 ou supérieur. Pour compiler, utilisez un JDK 17 ou 21 et le SDK Android 35 avec les build-tools 35.0.0.

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

APK de test dans `app/build/outputs/apk/debug/app-debug.apk`.

`tools/smoke-test.sh` utilise un JDK, Python avec Pillow et les polices listées dans `tools/tests/make_frames.py`. Il vérifie le lecteur sur des images de coins générées, la stabilisation des lectures et les règles de jeu.
