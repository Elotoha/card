# Coinche Coach

Prototype Android d’aide à la coinche. Il suit une donne et explique les règles de jeu à partir de la main connue.

## Suivre une donne

1. Dans **Donne**, indiquez le premier joueur, le sens de jeu, le contrat, le preneur et la hauteur de l’enchère. Avec un contrat renseigné, le gagnant de chaque pli ouvre le suivant.
2. Dans **Cartes**, saisissez vos huit cartes avant de commencer pour recevoir des conseils à votre tour. Vous pouvez aussi utiliser l’application sans renseigner la main pour suivre les cartes tombées.
3. Dans **Table**, activez la caméra arrière et cadrez la zone de pose. Les repères suivent les coins visibles, quelle que soit l’orientation des cartes. Un repère vert indique une carte déjà enregistrée. Laissez un coin lisible par carte et attendez l’enregistrement de la nouvelle carte avant de la recouvrir.
4. Si plusieurs cartes sont détectées ensemble, sélectionnez-les dans l’ordre de pose. Pour corriger une lecture, utilisez **Annuler la dernière**, puis retirez brièvement la carte du champ avant de la présenter de nouveau. **Saisir une carte** permet aussi de corriger un pli.
5. **Cartes** indique les cartes non jouées dans les quatre couleurs, y compris celles que vous avez encore en main.

Le suivi estime la position et l’orientation à partir des indices imprimés et des bords visibles. Si les deux bords du coin sont repérés, l’application dessine un repère en angle. Un repère gris signale un coin dont la carte reste incertaine. Les figures françaises (V, D, R) et internationales (J, Q, K) sont prises en charge. Une carte dont tous les coins sont cachés doit avoir été lue avant d’être recouverte ou être saisie manuellement. L’attribution au joueur dépend de l’ordre d’enregistrement.

Le conseil classe les cartes de la main selon les obligations de fournir, monter, couper et surcouper, y compris à tout atout et à sans atout. La recommandation applique une stratégie simple sur le pli en cours. Cette version prévoit la saisie manuelle de la main et conserve la donne en cours localement. Les images de la caméra sont analysées sur le téléphone.

## Compiler

Android 8.0 ou supérieur. Pour compiler, utilisez un JDK 17 ou 21 et le SDK Android 35 avec les build-tools 35.0.0.

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

APK de test dans `app/build/outputs/apk/debug/app-debug.apk`.

`tools/smoke-test.sh` utilise un JDK, Python avec Pillow et les polices listées dans `tools/tests/make_frames.py`. Il vérifie l’identité, la position et l’orientation sur des scènes générées, dont une pile de trois cartes et un éventail de quatre couleurs, puis teste le suivi temporel, la validation de l’ordre et les règles de jeu.
