<div align="center">

<img src="../images/icon.svg" width="96" alt="Icône de PocketSlicer">

# PocketSlicer

**Découpez des modèles 3D en G-code sur votre téléphone Android, avec vos propres réglages OrcaSlicer.**

Pas d’ordinateur, pas de cloud, pas de compte. Ouvrez un fichier STL, OBJ, STEP ou 3MF, touchez Découper, puis envoyez le G-code à votre imprimante.

[English](../../README.md) · [Deutsch](README.de.md) · **Français** · [Español](README.es.md) · [Nederlands](README.nl.md) · [简体中文](README.zh-CN.md)

[![Télécharger la bêta](https://img.shields.io/github/v/release/ReyvanZA/PocketSlicer?include_prereleases&label=T%C3%A9l%C3%A9charger%20la%20b%C3%AAta&color=1F6F5C)](https://github.com/ReyvanZA/PocketSlicer/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-1F6F5C)
[![Licence : AGPL-3.0](https://img.shields.io/badge/licence-AGPL--3.0-1F6F5C)](../../LICENSE)

<sub>Powered by the OrcaSlicer engine · ni développé ni approuvé par le projet OrcaSlicer</sub>

</div>

<p align="center">
  <img src="../screenshots/02-model.png" width="30%" alt="Un projet 3MF ouvert, avec sa taille, la vérification qu’il tient sur le plateau et les outils du modèle">
  &nbsp;
  <img src="../screenshots/09-3d-view.png" width="30%" alt="La vue 3D : la plaque sur le plateau de l’imprimante">
  &nbsp;
  <img src="../screenshots/05-result.png" width="30%" alt="Découpe terminée : durée d’impression, filament et coût">
</p>

<sub>Les captures d’écran montrent l’application en anglais.</sub>

## Pourquoi PocketSlicer

Vous avez trouvé un modèle sur votre téléphone, l’imprimante est juste à côté et l’ordinateur est éteint. PocketSlicer exécute le vrai moteur de découpe d’OrcaSlicer sur le téléphone lui-même : le G-code produit est celui que votre ordinateur produirait avec les mêmes réglages.

- **Vos réglages, pas des réglages génériques.** Importez un projet ou un G-code que vous avez découpé avec OrcaSlicer sur l’ordinateur, et le téléphone utilise exactement ces réglages d’imprimante, de filament et de traitement.
- **Fonctionne hors ligne.** La découpe se fait sur le téléphone et vos modèles et réglages ne le quittent jamais. Il n’y a ni compte ni serveur derrière l’application. Elle n’utilise le réseau que lorsque vous le demandez : pour télécharger un modèle depuis un lien partagé ou collé, ou pour envoyer du G-code à votre propre imprimante.
- **Rapide.** Un cube d’essai de 20 mm est découpé en moins d’une seconde sur un Galaxy S24 ; les modèles plus gros prennent quelques secondes.
- **Vérifiez avant de découper.** Une vue 3D montre la plaque sur le plateau de votre imprimante, y compris après chaque mise à l’échelle, pose à plat ou centrage : un modèle qui ne tient pas se voit tout de suite.
- **Directement vers l’imprimante.** Un seul appui envoie le G-code, par votre réseau domestique, à une imprimante Klipper (Mainsail) ou à OctoPrint, sans carte SD à transporter.
- **Pensé pour un téléphone.** De grands boutons, un chemin court du fichier au G-code, et, au premier plan, seulement les réglages que vous changez souvent. Tout le reste se trouve par une simple recherche. Sur une tablette, ou avec le téléphone à l’horizontale, les mêmes écrans affichent deux volets côte à côte.

## Ce que fait l’application

- 📂 **Ouvrir des modèles :** STL, 3MF, OBJ (comme modèle d’une seule couleur) et STEP (fichiers de CAO, transformés en maillage sur le téléphone avec le noyau de CAO d’OrcaSlicer), depuis le sélecteur de fichiers, « Ouvrir avec », le partage depuis une autre application ou un lien (liens https directs vers un fichier, GitHub et Dropbox ; les sites qui demandent une connexion, comme Printables, Thingiverse et MakerWorld, ne fonctionnent pas : téléchargez d’abord depuis le site).
- 🧩 **Projets 3MF :** choisissez une plaque, gardez la disposition définie sur l’ordinateur ou centrez sur le plateau. Les réglages propres aux objets, pièces et modificateurs du projet sont utilisés à la découpe.
- 🧊 **Vue 3D :** la plaque telle qu’elle sera découpée ; ce qui ne tient pas est en orange. Après la découpe, parcourez le G-code couche par couche.
- 📐 **Outils du modèle :** poser à plat, toucher une face pour la poser sur le plateau, déplacer et tourner, mettre à l’échelle, corriger les modèles dessinés en pouces ou en centimètres, ajuster au plateau ; après chaque changement, l’application vérifie que le modèle tient.
- ⚙️ **Profils :** des profils d’imprimante, de matériau et de traitement séparés, comme dans OrcaSlicer. Importez-les depuis un projet OrcaSlicer (.3mf) ou un G-code d’OrcaSlicer, modifiez leurs réglages, enregistrez, renommez, dupliquez ou supprimez.
- 🧪 **Impressions d’étalonnage :** tour de température, débit, tour de Pressure Advance et tour de rétraction ; vous pouvez enregistrer le résultat dans votre profil.
- 🖨️ **Envoi vers Mainsail ou OctoPrint :** envoyer ou lancer l’impression, puis l’application affiche la progression, les températures et l’état, avec pause, reprise et annulation, et la caméra de l’imprimante si vous le souhaitez.
- ⏱️ **Résultat :** durée d’impression, filament utilisé et coût du filament, puis enregistrement ou partage du G-code.
- 🌍 **Langues :** anglais, allemand, français, espagnol, néerlandais et chinois simplifié. Les noms et les textes d’aide des réglages viennent des traductions d’OrcaSlicer. Les autres textes de l’application ont été traduits par une IA (Claude) puis vérifiés ; aucun locuteur natif ne les a encore relus, les corrections sont les bienvenues.
- 🛡️ **Découpe sûre :** le moteur tourne dans son propre processus, avec un bouton Annuler dans la notification. Si le moteur plante ou manque de mémoire, l’application continue de fonctionner.

## Installation

PocketSlicer est en **bêta** et n’est pas encore sur le Play Store. Vous l’installez directement depuis cette page. Il faut Android 10 ou plus récent sur un téléphone 64 bits (presque tous les téléphones depuis 2019).

1. **Téléchargez l’APK sur votre téléphone.** Ouvrez la [dernière version](https://github.com/ReyvanZA/PocketSlicer/releases) et touchez `PocketSlicer-<version>.apk` sous **Assets**.
2. **Ouvrez le fichier téléchargé.** Touchez la notification de téléchargement, ou trouvez le fichier dans **Fichiers → Téléchargements**.
3. **Autorisez l’installation.** La première fois, Android demande si votre navigateur (ou l’application Fichiers) peut installer des applications. Touchez **Paramètres**, activez **Autoriser depuis cette source**, puis revenez en arrière.
4. **Touchez Installer.** Google Play Protect peut dire qu’il ne connaît pas cette application, parce qu’elle ne vient pas du Play Store. Touchez **Plus de détails → Installer quand même**.
5. **Ouvrez PocketSlicer.** Autorisez les notifications quand on vous le demande : la progression de la découpe et son bouton Annuler s’y trouvent.

La mise à jour se fait de la même façon : installez le nouvel APK par-dessus l’ancien, vos profils sont conservés.

## Votre première découpe en une minute

1. **Récupérez vos réglages (une seule fois).** Dans OrcaSlicer sur l’ordinateur, ouvrez un projet qui s’imprime bien sur votre imprimante et enregistrez-le (**Fichier → Enregistrer le projet**, un `.3mf`), ou gardez un G-code produit par OrcaSlicer. Copiez ce fichier sur le téléphone, puis dans PocketSlicer ouvrez le menu ⋮ → **Gérer les profils** et touchez **Importer depuis OrcaSlicer**. PocketSlicer inclut un profil Ender 3 Pro : vous pouvez donc aussi essayer tout de suite.
2. **Ouvrez un modèle.** Touchez **Ouvrir un modèle**, ou ouvrez un fichier STL, OBJ, STEP ou 3MF de vos téléchargements avec PocketSlicer.
3. **Vérifiez la plaque.** Modèle trop grand, ou dessiné en pouces ? Un appui suffit : **Ajuster au plateau** ou **Pouces → mm**. La vue **3D** sous « Préparer » montre le modèle sur le plateau.
4. **Découpez.** Touchez **Découper** en bas, puis **Aperçu** pour parcourir le G-code couche par couche, coloré par type (parois, remplissage, supports). Ensuite **Enregistrer le G-code** ou **Partager le G-code** pour le mettre sur la carte SD de l’imprimante, sur une clé USB ou dans l’interface web de l’imprimante, ou envoyez-le à une imprimante Klipper via Mainsail ou à une imprimante gérée par OctoPrint.

## Remarques sur la bêta

Cette bêta s’adresse à ceux qui veulent essayer la découpe sur téléphone et nous dire comment cela se passe. Elle a été testée sur un Samsung Galaxy S24 avec une Creality Ender 3 Pro (Marlin), et à chaque changement la sortie du moteur est comparée à celle d’OrcaSlicer 2.5.3 pour ordinateur.

- Un seul extrudeur. Les réglages propres aux objets, pièces, modificateurs et plages de hauteur d’un projet OrcaSlicer sont utilisés et affichés, mais pas modifiables sur le téléphone. Les réglages propres à la plaque, les générateurs et bloqueurs de supports et les zones peintes sont ignorés, avec un message.
- L’envoi vers OctoPrint est testé avec OctoPrint 1.11.8 et 2.0.3 et leur imprimante virtuelle, pas encore sur une vraie imprimante derrière OctoPrint.
- La vue 3D montre le modèle sur le plateau et, après une découpe, les extrusions du G-code couche par couche. Les déplacements à vide ne sont pas montrés.
- Avec les très gros modèles, la mémoire peut manquer sur les téléphones qui ont peu de RAM ; l’application vous prévient d’abord.
- Vous avez trouvé un problème, ou tout fonctionne sur votre téléphone et votre imprimante ? [Ouvrez un ticket](https://github.com/ReyvanZA/PocketSlicer/issues), avec la référence du téléphone et, si possible, le fichier 3D.

## Pour aller plus loin

La feuille de route et les informations pour les développeurs se trouvent dans le [README anglais](../../README.md#roadmap). Les documents pour les développeurs sont dans le dossier [docs](../PLAN.md).

## Licence

PocketSlicer est un logiciel libre sous licence GNU Affero General Public License v3.0, comme OrcaSlicer. Voir [LICENSE](../../LICENSE) et [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

PocketSlicer utilise le moteur d’OrcaSlicer (« Powered by the OrcaSlicer engine »). Il n’est ni affilié au projet OrcaSlicer ni approuvé par lui.
