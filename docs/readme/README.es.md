<div align="center">

<img src="../images/icon.svg" width="96" alt="Icono de PocketSlicer">

# PocketSlicer

**Convierta modelos 3D en G-code en su teléfono Android, con sus propios ajustes de OrcaSlicer.**

Sin ordenador, sin nube, sin cuenta. Abra un archivo STL, OBJ, STEP o 3MF, toque Laminar y envíe el G-code a su impresora.

[English](../../README.md) · [Deutsch](README.de.md) · [Français](README.fr.md) · **Español** · [Nederlands](README.nl.md) · [简体中文](README.zh-CN.md)

[![Descargar la beta](https://img.shields.io/github/v/release/ReyvanZA/PocketSlicer?include_prereleases&label=Descargar%20la%20beta&color=1F6F5C)](https://github.com/ReyvanZA/PocketSlicer/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-1F6F5C)
[![Licencia: AGPL-3.0](https://img.shields.io/badge/licencia-AGPL--3.0-1F6F5C)](../../LICENSE)

<sub>Powered by the OrcaSlicer engine · no desarrollado ni respaldado por el proyecto OrcaSlicer</sub>

</div>

<p align="center">
  <img src="../screenshots/02-model.png" width="30%" alt="Un proyecto 3MF abierto, con su tamaño, la comprobación de si cabe y las herramientas del modelo">
  &nbsp;
  <img src="../screenshots/09-3d-view.png" width="30%" alt="La vista 3D: la placa sobre la cama de la impresora">
  &nbsp;
  <img src="../screenshots/05-result.png" width="30%" alt="Laminado terminado: tiempo de impresión, filamento y coste">
</p>

<sub>Las capturas de pantalla muestran la aplicación en inglés.</sub>

## Por qué PocketSlicer

Ha encontrado un modelo en el teléfono, la impresora está justo al lado y el ordenador está apagado. PocketSlicer ejecuta el motor de laminado real de OrcaSlicer en el propio teléfono, así que el G-code que genera es el que su ordenador generaría con los mismos ajustes.

- **Sus ajustes, no unos ajustes genéricos.** Importe un proyecto o un G-code que generó con OrcaSlicer en el ordenador, y el teléfono usa exactamente esos ajustes de impresora, filamento y proceso.
- **Funciona sin conexión.** El laminado se hace en el teléfono y sus modelos y ajustes nunca salen de él. No hay cuenta ni servidor detrás de la aplicación. Solo usa la red cuando usted lo pide: para descargar un modelo de un enlace compartido o pegado, o para enviar G-code a su propia impresora.
- **Rápido.** Un cubo de prueba de 20 mm se lamina en menos de un segundo en un Galaxy S24; los modelos más grandes tardan unos segundos.
- **Véalo antes de laminar.** Una vista 3D muestra la placa sobre la cama de su impresora, también cada vez que escala, apoya o centra el modelo, de modo que enseguida se ve si no cabe.
- **Directo a la impresora.** Un toque envía el G-code por su red doméstica a una impresora Klipper (Mainsail) o a OctoPrint, sin tener que llevar una tarjeta SD.
- **Hecho para un teléfono.** Botones grandes, un camino corto del archivo al G-code y, al frente, solo los ajustes que cambia a menudo. Todo lo demás se encuentra con el buscador. En una tableta, o con el teléfono en horizontal, las mismas pantallas muestran dos paneles uno junto al otro.

## Qué hace la aplicación

- 📂 **Abrir modelos:** STL, 3MF, OBJ (como modelo de un solo color) y STEP (archivos CAD, convertidos en malla en el teléfono con el núcleo CAD de OrcaSlicer), desde el selector de archivos, «Abrir con», compartiendo desde otra aplicación o desde un enlace (enlaces https directos a un archivo, GitHub y Dropbox; los sitios que piden iniciar sesión, como Printables, Thingiverse y MakerWorld, no funcionan: descargue antes el archivo desde el sitio).
- 🧩 **Proyectos 3MF:** elija una placa, conserve la colocación del ordenador o centre en la cama. Los ajustes propios de los objetos, piezas y modificadores del proyecto se usan al laminar.
- 🧊 **Vista 3D:** la placa tal como se laminará; lo que no cabe se ve en naranja. Después de laminar, recorra el G-code capa a capa.
- 📐 **Herramientas del modelo:** apoyar en plano, tocar una cara para apoyarla en la cama, mover y girar, escalar, corregir modelos dibujados en pulgadas o centímetros, ajustar a la cama; tras cada cambio se comprueba si el modelo cabe.
- ⚙️ **Perfiles:** perfiles de impresora, material y proceso por separado, como en OrcaSlicer. Impórtelos desde un proyecto de OrcaSlicer (.3mf) o desde G-code de OrcaSlicer, edite sus ajustes y guarde, renombre, duplique o elimine los perfiles.
- 🧪 **Impresiones de calibración:** torre de temperatura, flujo, torre de Pressure Advance y torre de retracción; el resultado se puede guardar en su perfil.
- 🖨️ **Enviar a Mainsail u OctoPrint:** enviar o iniciar la impresión; después la aplicación muestra el progreso, las temperaturas y el estado, con botones para pausar, reanudar y cancelar, y la cámara de la impresora si lo desea.
- ⏱️ **Resultado:** tiempo de impresión, filamento usado y coste del filamento; después guarde o comparta el G-code.
- 🌍 **Idiomas:** inglés, alemán, francés, español, neerlandés y chino simplificado. Los nombres y los textos de ayuda de los ajustes son las traducciones de OrcaSlicer. Los demás textos de la aplicación los tradujo una IA (Claude) y se comprobaron después; todavía no los ha leído ningún hablante nativo, y las correcciones son bienvenidas.
- 🛡️ **Laminado seguro:** el motor se ejecuta en su propio proceso, con un botón Cancelar en la notificación. Si el motor falla o se queda sin memoria, la aplicación sigue funcionando.

## Instalación

PocketSlicer está en **beta** y todavía no está en la Play Store. Se instala directamente desde esta página. Necesita Android 10 o posterior en un teléfono de 64 bits (casi todos los teléfonos desde 2019).

1. **Descargue el APK en el teléfono.** Abra la [última versión](https://github.com/ReyvanZA/PocketSlicer/releases) y toque `PocketSlicer-<versión>.apk` en **Assets**.
2. **Abra el archivo descargado.** Toque la notificación de descarga, o busque el archivo en **Archivos → Descargas**.
3. **Permita la instalación.** La primera vez, Android pregunta si su navegador (o la aplicación Archivos) puede instalar aplicaciones. Toque **Ajustes**, active **Permitir desde esta fuente** y vuelva atrás.
4. **Toque Instalar.** Google Play Protect puede decir que no conoce la aplicación, porque no viene de la Play Store. Toque **Más detalles → Instalar de todos modos**.
5. **Abra PocketSlicer.** Permita las notificaciones cuando se le solicite: el progreso del laminado y su botón Cancelar están ahí.

Actualizar es igual: instale el nuevo APK sobre el anterior y sus perfiles se conservan.

## Su primer laminado en un minuto

1. **Traiga sus ajustes (una sola vez).** En OrcaSlicer en el ordenador, abra un proyecto que se imprima bien en su impresora y guárdelo (**Archivo → Guardar proyecto**, un `.3mf`), o conserve un G-code generado por OrcaSlicer. Copie ese archivo al teléfono; en PocketSlicer abra el menú ⋮ → **Gestionar perfiles** y toque **Importar de OrcaSlicer**. PocketSlicer incluye un perfil de Ender 3 Pro, así que también puede probarlo enseguida.
2. **Abra un modelo.** Toque **Abrir modelo**, o abra con PocketSlicer un archivo STL, OBJ, STEP o 3MF de sus descargas.
3. **Compruebe la placa.** ¿El modelo es demasiado grande o está dibujado en pulgadas? Un toque lo arregla: **Ajustar a la cama** o **Pulgadas → mm**. La vista **3D** de «Preparar» muestra el modelo en la cama.
4. **Lamine.** Toque **Laminar** abajo y luego **Previsualizar** para recorrer el G-code capa a capa, coloreado por tipo (paredes, relleno, soportes). Después **Guardar G-code** o **Compartir G-code** para llevarlo a la tarjeta SD de la impresora, a una memoria USB o a la interfaz web de la impresora, o envíelo a una impresora Klipper mediante Mainsail o a una impresora controlada por OctoPrint.

## Notas de la beta

Esta beta es para quienes quieren probar el laminado en el teléfono y contarnos cómo les va. Se ha probado en un Samsung Galaxy S24 con una Creality Ender 3 Pro (Marlin), y en cada cambio se compara la salida del motor con la de OrcaSlicer 2.5.3 de escritorio.

- Un solo extrusor. Los ajustes propios de los objetos, piezas, modificadores y rangos de altura de un proyecto de OrcaSlicer se usan y se muestran, pero no se editan en el teléfono. Los ajustes propios de la placa, los forzadores y bloqueadores de soportes y las zonas pintadas se omiten, con un aviso.
- El envío a OctoPrint está probado con OctoPrint 1.11.8 y 2.0.3 y sus impresoras virtuales, aún no con una impresora real detrás de OctoPrint.
- La vista 3D muestra el modelo en la cama y, tras laminar, las extrusiones del G-code capa a capa. Los movimientos de desplazamiento no se muestran.
- Con modelos muy grandes, la memoria puede agotarse en teléfonos con poca RAM; la aplicación se lo advierte antes.
- ¿Ha encontrado un problema, o funciona en su teléfono y su impresora? [Abra una incidencia](https://github.com/ReyvanZA/PocketSlicer/issues), con el modelo del teléfono y, si puede, el archivo del modelo.

## Para saber más

La hoja de ruta y la información para desarrolladores están en el [README en inglés](../../README.md#roadmap). Los documentos para desarrolladores están en la carpeta [docs](../PLAN.md).

## Licencia

PocketSlicer es software libre bajo la GNU Affero General Public License v3.0, igual que OrcaSlicer. Vea [LICENSE](../../LICENSE) y [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

PocketSlicer funciona con el motor de OrcaSlicer (Powered by the OrcaSlicer engine). No está afiliado al proyecto OrcaSlicer ni respaldado por él.
