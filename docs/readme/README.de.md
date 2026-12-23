<div align="center">

<img src="../images/icon.svg" width="96" alt="PocketSlicer-Symbol">

# PocketSlicer

**Slicen Sie 3D-Modelle direkt auf Ihrem Android-Telefon zu G-Code, mit Ihren eigenen OrcaSlicer-Einstellungen.**

Kein Computer, keine Cloud, kein Konto. Öffnen Sie eine STL-, OBJ-, STEP- oder 3MF-Datei, tippen Sie auf Slicen und senden Sie den G-Code an Ihren Drucker.

[English](../../README.md) · **Deutsch** · [Français](README.fr.md) · [Español](README.es.md) · [Nederlands](README.nl.md) · [简体中文](README.zh-CN.md)

[![Beta herunterladen](https://img.shields.io/github/v/release/ReyvanZA/PocketSlicer?include_prereleases&label=Beta%20herunterladen&color=1F6F5C)](https://github.com/ReyvanZA/PocketSlicer/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-1F6F5C)
[![Lizenz: AGPL-3.0](https://img.shields.io/badge/Lizenz-AGPL--3.0-1F6F5C)](../../LICENSE)

<sub>Powered by the OrcaSlicer engine · nicht vom OrcaSlicer-Projekt entwickelt oder gebilligt</sub>

</div>

<p align="center">
  <img src="../screenshots/02-model.png" width="30%" alt="Ein geöffnetes 3MF-Projekt mit Größe, Prüfung, ob es passt, und Modellwerkzeugen">
  &nbsp;
  <img src="../screenshots/09-3d-view.png" width="30%" alt="Die 3D-Ansicht: die Platte auf dem Druckbett des Druckers">
  &nbsp;
  <img src="../screenshots/05-result.png" width="30%" alt="Slicen abgeschlossen: Druckzeit, Filament und Kosten">
</p>

<sub>Die Screenshots zeigen die App auf Englisch.</sub>

## Warum PocketSlicer

Sie haben ein Modell auf dem Telefon gefunden, der Drucker steht direkt neben Ihnen, und der Computer ist aus. PocketSlicer führt die echte OrcaSlicer-Slicing-Engine auf dem Telefon selbst aus, sodass der erzeugte G-Code derselbe ist, den Ihr Computer mit denselben Einstellungen erzeugen würde.

- **Ihre Einstellungen, keine Standardwerte.** Importieren Sie ein Projekt oder einen G-Code, den Sie am Computer mit OrcaSlicer erzeugt haben, und das Telefon verwendet genau diese Drucker-, Filament- und Prozesseinstellungen.
- **Funktioniert offline.** Das Slicen läuft auf dem Telefon, Ihre Modelle und Einstellungen verlassen es nie. Es gibt kein Konto und keinen Server hinter der App. Das Netzwerk nutzt die App nur, wenn Sie es verlangen: um ein Modell von einem geteilten oder eingefügten Link herunterzuladen oder um G-Code an Ihren eigenen Drucker zu senden.
- **Schnell.** Ein 20-mm-Testwürfel ist auf einem Galaxy S24 in weniger als einer Sekunde geslict, größere Modelle brauchen einige Sekunden.
- **Ansehen, bevor Sie slicen.** Eine 3D-Ansicht zeigt die Platte auf dem Druckbett Ihres Druckers, auch nach jedem Skalieren, Hinlegen oder Zentrieren, sodass ein Modell, das nicht passt, sofort auffällt.
- **Direkt zum Drucker.** Ein Tipp sendet den G-Code über Ihr Heimnetzwerk an einen Klipper-Drucker (Mainsail) oder an OctoPrint, ohne SD-Karte.
- **Für das Telefon gemacht.** Große Schaltflächen, ein kurzer Weg von der Datei zum G-Code und im Vordergrund nur die Einstellungen, die Sie oft ändern. Alles andere finden Sie über die Suche. Auf einem Tablet oder mit quer gehaltenem Telefon zeigen dieselben Bildschirme zwei Bereiche nebeneinander.

## Was die App kann

- 📂 **Modelle öffnen:** STL, 3MF, OBJ (als einfarbiges Modell) und STEP (CAD-Dateien, auf dem Telefon mit dem CAD-Kernel von OrcaSlicer in ein Netz umgewandelt), über die Dateiauswahl, „Öffnen mit“, Teilen aus einer anderen App oder über einen Link (direkte https-Dateilinks, GitHub und Dropbox; Seiten mit Anmeldung wie Printables, Thingiverse und MakerWorld funktionieren nicht, laden Sie die Datei dort zuerst herunter).
- 🧩 **3MF-Projekte:** Platte wählen, die Platzierung vom Computer behalten oder auf dem Bett zentrieren. Eigene Einstellungen der Objekte, Teile und Modifikatoren im Projekt werden beim Slicen verwendet.
- 🧊 **3D-Ansicht:** die Platte so, wie sie geslict wird; was nicht passt, ist orange. Nach dem Slicen gehen Sie den G-Code Schicht für Schicht durch.
- 📐 **Modellwerkzeuge:** flach hinlegen, eine Fläche antippen und auf das Bett legen, verschieben und drehen, skalieren, in Zoll oder Zentimetern gezeichnete Modelle korrigieren, passend zum Bett skalieren; nach jeder Änderung prüft die App, ob das Modell passt.
- ⚙️ **Profile:** getrennte Drucker-, Material- und Prozessprofile wie in OrcaSlicer. Importieren Sie sie aus einem OrcaSlicer-Projekt (.3mf) oder aus OrcaSlicer-G-Code, bearbeiten Sie ihre Einstellungen, und speichern, duplizieren oder löschen Sie die Profile oder benennen Sie sie um.
- 🧪 **Kalibrierdrucke:** Temperaturturm, Durchflusstest, Pressure-Advance-Turm und Rückzugsturm; das Ergebnis lässt sich in Ihr Profil übernehmen.
- 🖨️ **An Mainsail oder OctoPrint senden:** hochladen oder direkt drucken, danach zeigt die App Fortschritt, Temperaturen und Status mit Pause, Fortsetzen und Abbrechen, auf Wunsch mit der Kamera des Druckers.
- ⏱️ **Ergebnis:** Druckzeit, Filamentverbrauch und Filamentkosten, dann G-Code speichern oder teilen.
- 🌍 **Sprachen:** Englisch, Deutsch, Französisch, Spanisch, Niederländisch und vereinfachtes Chinesisch. Die Namen und Hilfetexte der Einstellungen stammen aus den OrcaSlicer-Übersetzungen. Die übrigen Texte der App hat eine KI (Claude) übersetzt und danach geprüft; ein Muttersprachler hat sie noch nicht gelesen, Korrekturen sind willkommen.
- 🛡️ **Sicheres Slicen:** Die Engine läuft in einem eigenen Prozess, mit einer Schaltfläche „Abbrechen“ in der Benachrichtigung. Stürzt die Engine ab oder reicht ihr der Speicher nicht, läuft die App weiter.

## Installation

PocketSlicer ist eine **Beta-Version** und noch nicht im Play Store. Sie installieren die App direkt von dieser Seite. Sie braucht Android 10 oder neuer auf einem 64-Bit-Telefon (fast jedes Telefon seit 2019).

1. **APK auf dem Telefon herunterladen.** Öffnen Sie das [neueste Release](https://github.com/ReyvanZA/PocketSlicer/releases) und tippen Sie unter **Assets** auf `PocketSlicer-<Version>.apk`.
2. **Heruntergeladene Datei öffnen.** Tippen Sie auf die Benachrichtigung zum Download oder suchen Sie die Datei unter **Dateien → Downloads**.
3. **Installation erlauben.** Beim ersten Mal fragt Android, ob Ihr Browser (oder die Dateien-App) Apps installieren darf. Tippen Sie auf **Einstellungen**, schalten Sie **Aus dieser Quelle zulassen** ein und gehen Sie zurück.
4. **Auf Installieren tippen.** Google Play Protect meldet eventuell, dass die App unbekannt ist, weil sie nicht aus dem Play Store stammt. Tippen Sie auf **Weitere Details → Trotzdem installieren**.
5. **PocketSlicer öffnen.** Erlauben Sie Benachrichtigungen, wenn Sie gefragt werden: Der Slicing-Fortschritt und die Schaltfläche „Abbrechen“ erscheinen dort.

Ein Update geht genauso: Installieren Sie die neue APK über die alte, Ihre Profile bleiben erhalten.

## In einer Minute zum ersten G-Code

1. **Ihre Einstellungen mitbringen (einmalig).** Öffnen Sie in OrcaSlicer am Computer ein Projekt, das sich auf Ihrem Drucker gut drucken lässt, und speichern Sie es (**Datei → Projekt speichern**, eine `.3mf`), oder behalten Sie einen G-Code, den OrcaSlicer erzeugt hat. Kopieren Sie die Datei auf das Telefon, öffnen Sie in PocketSlicer das Menü ⋮ → **Profile verwalten** und tippen Sie auf **Aus OrcaSlicer importieren**. PocketSlicer enthält ein Ender-3-Pro-Profil, Sie können also auch sofort loslegen.
2. **Modell öffnen.** Tippen Sie auf **Modell öffnen** oder öffnen Sie eine STL-, OBJ-, STEP- oder 3MF-Datei aus Ihren Downloads mit PocketSlicer.
3. **Platte prüfen.** Zu groß oder in Zoll gezeichnet? Ein Tipp genügt: **Passend skalieren** oder **Zoll → mm**. Die **3D-Ansicht** unter „Vorbereiten“ zeigt das Modell auf dem Bett.
4. **Slicen.** Tippen Sie unten auf **Slicen**, dann auf **Vorschau**, um den G-Code Schicht für Schicht nach Linientyp eingefärbt (Wände, Füllung, Stützen) anzusehen. Danach **G-Code speichern** oder **G-Code teilen**, um ihn auf die SD-Karte des Druckers, einen USB-Stick oder in die Weboberfläche Ihres Druckers zu bringen, oder senden Sie ihn an einen Klipper-Drucker (über Mainsail) oder an einen Drucker mit OctoPrint.

## Hinweise zur Beta

Diese Beta ist für alle gedacht, die das Slicen auf dem Telefon ausprobieren und uns sagen wollen, wie es läuft. Getestet wurde sie auf einem Samsung Galaxy S24 mit einem Creality Ender 3 Pro (Marlin); bei jeder Änderung wird die Ausgabe der Engine mit dem Desktop-OrcaSlicer 2.5.3 verglichen.

- Nur ein Extruder wird unterstützt. Eigene Einstellungen der Objekte, Teile, Modifikatoren und Höhenbereiche eines OrcaSlicer-Projekts werden verwendet und angezeigt, aber nicht auf dem Telefon bearbeitet. Plattenspezifische Einstellungen, Stützen-Erzwinger und -Blocker sowie Bemalungen werden mit einem Hinweis übersprungen.
- Das Senden an OctoPrint ist mit OctoPrint 1.11.8 und 2.0.3 und deren virtuellem Drucker getestet, noch nicht an einem echten Drucker hinter OctoPrint.
- Die 3D-Ansicht zeigt das Modell auf dem Bett und nach dem Slicen die Extrusionen des G-Codes Schicht für Schicht. Leerfahrten werden nicht gezeigt.
- Sehr große Modelle können auf Telefonen mit wenig RAM den verfügbaren Speicher überschreiten; die App warnt Sie vorher.
- Haben Sie ein Problem gefunden, oder läuft PocketSlicer auf Ihrem Telefon und mit Ihrem Drucker? Bitte [eröffnen Sie ein Issue](https://github.com/ReyvanZA/PocketSlicer/issues), mit dem Telefonmodell und wenn möglich der Modelldatei.

## Weiterlesen

Die Roadmap und die Hinweise für Entwickler stehen in der [englischen README](../../README.md#roadmap). Die Dokumente für Entwickler liegen im Ordner [docs](../PLAN.md).

## Lizenz

PocketSlicer ist freie Software unter der GNU Affero General Public License v3.0, wie OrcaSlicer. Siehe [LICENSE](../../LICENSE) und [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

PocketSlicer basiert auf der OrcaSlicer-Engine („Powered by the OrcaSlicer engine“). Es ist weder mit dem OrcaSlicer-Projekt verbunden noch von ihm gebilligt.
