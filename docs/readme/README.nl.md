<div align="center">

<img src="../images/icon.svg" width="96" alt="PocketSlicer-pictogram">

# PocketSlicer

**Slice 3D-modellen naar G-code op je Android-telefoon, met je eigen OrcaSlicer-instellingen.**

Geen computer, geen cloud, geen account. Open een STL-, OBJ-, STEP- of 3MF-bestand, tik op Slicen en stuur de G-code naar je printer.

[English](../../README.md) · [Deutsch](README.de.md) · [Français](README.fr.md) · [Español](README.es.md) · **Nederlands** · [简体中文](README.zh-CN.md)

[![Beta downloaden](https://img.shields.io/github/v/release/ReyvanZA/PocketSlicer?include_prereleases&label=Beta%20downloaden&color=1F6F5C)](https://github.com/ReyvanZA/PocketSlicer/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-1F6F5C)
[![Licentie: AGPL-3.0](https://img.shields.io/badge/licentie-AGPL--3.0-1F6F5C)](../../LICENSE)

<sub>Powered by the OrcaSlicer engine · niet gemaakt of onderschreven door het OrcaSlicer-project</sub>

</div>

<p align="center">
  <img src="../screenshots/02-model.png" width="30%" alt="Een geopend 3MF-project, met formaat, controle of het past en modelgereedschap">
  &nbsp;
  <img src="../screenshots/09-3d-view.png" width="30%" alt="De 3D-weergave: de plaat op het printbed van de printer">
  &nbsp;
  <img src="../screenshots/05-result.png" width="30%" alt="Slicen klaar: printtijd, filament en kosten">
</p>

<sub>De schermafbeeldingen tonen de app in het Engels.</sub>

## Waarom PocketSlicer

Je hebt een model op je telefoon gevonden, de printer staat vlakbij en de computer is uit. PocketSlicer draait de echte slicing-engine van OrcaSlicer op de telefoon zelf, zodat de G-code die het maakt dezelfde is die je computer met dezelfde instellingen zou maken.

- **Jouw instellingen, geen standaardinstellingen.** Importeer een project of G-code die je op de computer met OrcaSlicer hebt gemaakt, en de telefoon gebruikt precies die printer-, filament- en procesinstellingen.
- **Werkt offline.** Het slicen gebeurt op de telefoon en je modellen en instellingen verlaten hem nooit. Er is geen account en geen server achter de app. De app gebruikt het netwerk alleen als jij erom vraagt: om een model te downloaden via een gedeelde of geplakte link, of om G-code naar je eigen printer te sturen.
- **Snel.** Een testkubus van 20 mm is op een Galaxy S24 in minder dan een seconde geslicet; bij grotere modellen duurt het een paar seconden.
- **Bekijk het voordat je slicet.** Een 3D-weergave toont de plaat op het bed van je printer, ook na elke keer schalen, plat leggen of centreren, zodat je meteen ziet als een model niet past.
- **Rechtstreeks naar de printer.** Eén tik stuurt de G-code via je thuisnetwerk naar een Klipper-printer (Mainsail) of naar OctoPrint, zonder SD-kaart.
- **Gemaakt voor een telefoon.** Grote knoppen, een korte weg van bestand naar G-code en vooraan alleen de instellingen die je vaak wijzigt. Al het andere is één zoekopdracht verderop. Op een tablet, of met de telefoon op zijn kant, tonen dezelfde schermen twee panelen naast elkaar.

## Wat de app kan

- 📂 **Modellen openen:** STL, 3MF, OBJ (als eenkleurig model) en STEP (CAD-bestanden, op de telefoon omgezet in een mesh met de CAD-kernel van OrcaSlicer), via de bestandskiezer, "Openen met", delen vanuit een andere app of via een link (directe https-bestandslinks, GitHub en Dropbox; sites waarvoor je moet inloggen, zoals Printables, Thingiverse en MakerWorld, werken niet: download het bestand daar eerst zelf).
- 🧩 **3MF-projecten:** kies een plaat, behoud de plaatsing van de computer of centreer op het bed. Eigen instellingen van de objecten, onderdelen en modifiers in het project worden bij het slicen gebruikt.
- 🧊 **3D-weergave:** de plaat precies zoals die geslicet gaat worden; wat niet past is oranje. Na het slicen kun je de G-code laag voor laag doorlopen.
- 📐 **Modelgereedschap:** plat leggen, een vlak aantikken om het op het bed te leggen, verplaatsen en draaien, schalen, modellen corrigeren die in inches of centimeters zijn getekend, passend maken voor het bed; na elke wijziging controleert de app of het model past.
- ⚙️ **Profielen:** aparte printer-, materiaal- en procesprofielen, net als in OrcaSlicer. Importeer ze uit een OrcaSlicer-project (.3mf) of uit OrcaSlicer-G-code, bewerk de instellingen, en sla de profielen op, hernoem, dupliceer of verwijder ze.
- 🧪 **Kalibratieprints:** temperatuurtoren, flow, pressure-advance-toren en retractietoren; het resultaat kun je in je profiel opslaan.
- 🖨️ **Naar Mainsail of OctoPrint sturen:** versturen of meteen printen; daarna toont de app voortgang, temperaturen en status, met pauzeren, hervatten en annuleren, en desgewenst de camera van de printer.
- ⏱️ **Resultaat:** printtijd, gebruikt filament en filamentkosten, daarna de G-code opslaan of delen.
- 🌍 **Talen:** Engels, Duits, Frans, Spaans, Nederlands en vereenvoudigd Chinees. De namen en helpteksten van de instellingen zijn de vertalingen van OrcaSlicer zelf. De overige teksten van de app zijn door een AI (Claude) vertaald en daarna gecontroleerd; een moedertaalspreker heeft ze nog niet gelezen, correcties zijn welkom.
- 🛡️ **Veilig slicen:** de engine draait in een eigen proces, met een knop Annuleren in de melding. Als de engine crasht of te weinig geheugen heeft, blijft de app gewoon werken.

## Installeren

PocketSlicer is in **bèta** en staat nog niet in de Play Store. Je installeert de app rechtstreeks vanaf deze pagina. Je hebt Android 10 of nieuwer nodig op een 64-bitstelefoon (bijna elke telefoon sinds 2019).

1. **Download de APK op je telefoon.** Open de [laatste release](https://github.com/ReyvanZA/PocketSlicer/releases) en tik onder **Assets** op `PocketSlicer-<versie>.apk`.
2. **Open het gedownloade bestand.** Tik op de downloadmelding, of zoek het bestand onder **Bestanden → Downloads**.
3. **Sta de installatie toe.** De eerste keer vraagt Android of je browser (of de app Bestanden) apps mag installeren. Tik op **Instellingen**, zet **Toestaan vanuit deze bron** aan en ga terug.
4. **Tik op Installeren.** Google Play Protect kan melden dat het de app niet kent, omdat hij niet uit de Play Store komt. Tik op **Meer details → Toch installeren**.
5. **Open PocketSlicer.** Sta meldingen toe als erom gevraagd wordt: de voortgang van het slicen en de knop Annuleren staan daar.

Updaten gaat op dezelfde manier: installeer de nieuwe APK over de oude heen en je profielen blijven behouden.

## Je eerste slice in een minuut

1. **Breng je instellingen mee (eenmalig).** Open in OrcaSlicer op de computer een project dat zich goed laat printen op jouw printer en sla het op (**Bestand → Project opslaan**, een `.3mf`), of bewaar een G-code die OrcaSlicer heeft gemaakt. Kopieer dat bestand naar de telefoon, open in PocketSlicer het menu ⋮ → **Profielen beheren** en tik op **Importeren uit OrcaSlicer**. PocketSlicer bevat een Ender 3 Pro-profiel, dus je kunt het ook meteen proberen.
2. **Open een model.** Tik op **Model openen**, of open een STL-, OBJ-, STEP- of 3MF-bestand uit je downloads met PocketSlicer.
3. **Controleer de plaat.** Te groot of getekend in inches? Eén tik lost het op: **Passend maken** of **Inch → mm**. De **3D**-weergave onder "Voorbereiden" toont het model op het bed.
4. **Slice.** Tik onderaan op **Slicen**, daarna op **Voorbeeld** om de G-code laag voor laag door te lopen, gekleurd per lijntype (wanden, vulling, support). Daarna **G-code opslaan** of **G-code delen** om hem op de SD-kaart van de printer, een USB-stick of de webinterface van je printer te zetten, of stuur hem naar een Klipper-printer (via Mainsail) of naar een printer met OctoPrint.

## Bèta-opmerkingen

Deze bèta is voor mensen die het slicen op de telefoon willen uitproberen en ons willen vertellen hoe het gaat. De app is getest op een Samsung Galaxy S24 met een Creality Ender 3 Pro (Marlin), en bij elke wijziging wordt de uitvoer van de engine vergeleken met die van OrcaSlicer 2.5.3 op de computer.

- Eén extruder. Eigen instellingen van de objecten, onderdelen, modifiers en hoogtebereiken van een OrcaSlicer-project worden gebruikt en getoond, maar niet op de telefoon bewerkt. Instellingen per plaat, support enforcers, support blockers en geverfde gebieden worden overgeslagen, met een melding.
- Versturen naar OctoPrint is getest met OctoPrint 1.11.8 en 2.0.3 en hun virtuele printer, nog niet op een echte printer achter OctoPrint.
- De 3D-weergave toont het model op het bed en, na het slicen, de extrusies van de G-code laag voor laag. Verplaatsingen zonder extrusie worden niet getoond.
- Bij zeer grote modellen kan het geheugen vol raken op telefoons met weinig RAM; de app waarschuwt je eerst.
- Heb je een probleem gevonden, of werkt het juist goed op jouw telefoon en printer? [Open een issue](https://github.com/ReyvanZA/PocketSlicer/issues), met het telefoonmodel en, als het kan, het modelbestand.

## Meer lezen

De roadmap en de informatie voor ontwikkelaars staan in de [Engelse README](../../README.md#roadmap). De documenten voor ontwikkelaars staan in de map [docs](../PLAN.md).

## Licentie

PocketSlicer is vrije software onder de GNU Affero General Public License v3.0, net als OrcaSlicer. Zie [LICENSE](../../LICENSE) en [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

PocketSlicer gebruikt de engine van OrcaSlicer ("Powered by the OrcaSlicer engine"). De app is niet verbonden met het OrcaSlicer-project en wordt er niet door onderschreven.
