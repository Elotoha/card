# Coinche Coach

Prototype Android d’aide à la coinche. Il suit une donne et explique les règles de jeu à partir de la main connue.

## Suivre une donne

1. Dans **Ma main**, saisissez vos huit cartes pour recevoir des conseils à votre tour. Vous pouvez aussi continuer vers les annonces pour suivre les cartes sans renseigner la main. Les quatre couleurs affichent les cartes qui restent en jeu.
2. Dans **Annonces**, indiquez le premier joueur, le sens de jeu, le contrat, le preneur et la hauteur de l’enchère. Le contrat permet de calculer qui remporte le pli et qui ouvre le suivant.
3. Dans **Caméra**, la flèche indique le prochain joueur depuis votre place. Activez la caméra arrière, cadrez la zone de pose et laissez un coin lisible par carte. La caméra affiche toutes les cartes identifiées dans son champ. Les cartes jouées sont regroupées par plis de quatre. Un repère vert indique une carte enregistrée.
4. Les cartes confirmées sont enregistrées dans leur ordre de première apparition. Si plusieurs cartes apparaissent dans la même image, sélectionnez-les dans l’ordre de pose. Pour corriger une lecture, utilisez **Annuler la dernière**, puis retirez brièvement la carte du champ avant de la présenter de nouveau. **Saisir une carte** permet aussi de corriger un pli.

**Caméra → Tester une photo** analyse un fichier de votre galerie et affiche les cartes lues sur la photo, sans l’ajouter à la donne.

Le détecteur cherche d’abord les contours des cartes entières et redresse chaque carte pour lire ses indices. Il utilise aussi les coins visibles des cartes superposées. Le 10 peut être lu comme deux chiffres distincts. Si les bords du coin sont repérés, l’application dessine un repère en angle. Un repère gris signale un coin dont la carte reste incertaine. Les figures françaises (V, D, R) et internationales (J, Q, K) sont prises en charge. Une carte dont tous les coins sont cachés doit avoir été lue avant d’être recouverte ou être saisie manuellement. L’attribution au joueur dépend de l’ordre d’enregistrement.

Le conseil classe les cartes de la main selon les obligations de fournir, monter, couper et surcouper, y compris à tout atout et à sans atout. La recommandation applique une stratégie simple sur le pli en cours. Cette version prévoit la saisie manuelle de la main et conserve la donne en cours localement. Les images de la caméra sont analysées sur le téléphone.

## Compiler

Android 8.0 ou supérieur. Pour compiler, utilisez un JDK 17 ou 21 et le SDK Android 35 avec les build-tools 35.0.0.

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

APK de test dans `app/build/outputs/apk/debug/app-debug.apk`.

`tools/smoke-test.sh` utilise un JDK, Python avec Pillow et les polices listées dans `tools/tests/make_frames.py`. Il vérifie l’identité, la position et l’orientation sur des scènes générées, dont une pile de trois cartes, un roi de pique isolé, des indices étroits et une table de dix cartes. Il teste aussi l’ordre d’apparition et le passage d’un joueur au suivant.
