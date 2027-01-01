<p align="center">
  <img src="docs/images/banner.jpg" alt="Bonfire" width="100%">
</p>

<p align="center">
  <a href="https://github.com/dfdx047/Bonfire/releases"><img src="https://img.shields.io/github/v/release/dfdx047/Bonfire?include_prereleases&style=for-the-badge&label=download&color=E8822A&logo=android&logoColor=white" alt="Download"></a>
  <a href="https://github.com/dfdx047/Bonfire/releases"><img src="https://img.shields.io/github/downloads/dfdx047/Bonfire/total?style=for-the-badge&color=3A2414&label=downloads" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 11+">
  <img src="https://img.shields.io/badge/arm64-ARMv8.0%2B-555?style=for-the-badge" alt="arm64">
  <img src="https://img.shields.io/badge/GPU-Adreno%20%7C%20Turnip%20%7C%20Mali-8A5A2B?style=for-the-badge&logo=vulkan&logoColor=white" alt="GPU">
</p>

<p align="center">
  <a href="https://ko-fi.com/dfdx047"><img alt="Ko-fi" src="https://img.shields.io/badge/Ko--fi-dfdx047-dda05a?style=flat-square&logo=ko-fi&logoColor=white"></a>
  <a href="https://www.youtube.com/@DFDX47"><img alt="YouTube" src="https://img.shields.io/badge/YouTube-DFDX47-c4302b?style=flat-square&logo=youtube&logoColor=white"></a>
  <a href="https://discord.gg/nXSANX9V6k"><img alt="Discord" src="https://img.shields.io/badge/Discord-DFD-5865F2?style=flat-square&logo=discord&logoColor=white"></a>
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.pt-BR.md">Português</a> · <b>Español</b>
  <br>
  <a href="CHANGELOG.es.md">Changelog</a> · <a href="#hoja-de-ruta">Hoja de ruta</a> · <a href="https://github.com/dfdx047/Bonfire/releases">Releases</a>
</p>

**Bonfire** ejecuta cuatro versiones de Dark Souls de forma nativa en Android, desde un solo launcher:

| Juego | Versión de origen | Cómo funciona |
|---|---|---|
| **Dark Souls** | Xbox 360 | PowerPC recompilado estáticamente a ARM64, sobre el [ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk) |
| **Dark Souls II: Scholar of the First Sin** | Xbox 360 | lo mismo |
| **Dark Souls: Prepare to Die Edition** | PC | x86 recompilado estáticamente a ARM64, con DXVK |
| **Dark Souls III** | PS4 | x86-64 traducido de antemano a ARM64 (AOT), con runtime propio |

No hay CPU emulada: el código de cada juego ya va compilado para ARM64. La imagen sale en Vulkan (driver del sistema,
Turnip o PanVK), con un launcher hecho para móviles y portátiles, controles táctiles hechos para estos juegos, soporte
de mando, upscalers y generación de fotogramas.

> [!IMPORTANT]
> Proyecto de fans, sin relación con FromSoftware ni Bandai Namco. Todas las marcas pertenecen a sus dueños.
> **La app no incluye ningún archivo de los juegos.** Necesitas tu propia copia legal de cada juego, importada desde el
> launcher.

## Capturas

<p align="center">
  <img src="docs/images/launcher.jpg" width="24%" alt="Launcher">
  <img src="docs/images/launcher_settings.jpg" width="24%" alt="Ajustes del launcher">
  <img src="docs/images/launcher_ptbr_overlay.jpg" width="24%" alt="Selector de idioma y overlay de traducción/doblaje">
</p>

<p align="center">
  <img src="docs/images/ds1_ptbr_overlay.jpg" width="49%" alt="DS1 ejecutándose con overlay de traducción + doblaje PT-BR">
  <img src="docs/images/ds2_poco_720p_v045.jpg" width="49%" alt="DS2 SotFS a 720p en el Poco X6 Pro (v0.4.5)">
  <img src="docs/images/ds1_poco_720p.jpg" width="49%" alt="DS1 a 720p en el Poco X6 Pro, controles táctiles">
  <img src="docs/images/ds2_poco_720p.jpg" width="49%" alt="DS2 SotFS a 720p en el Poco X6 Pro, estirado">
  <img src="docs/images/ds1_poco_540p_fsr.jpg" width="49%" alt="DS1 a 540p con FSR 1 + FXAA">
  <img src="docs/images/ds2_poco_540p.jpg" width="49%" alt="DS2 SotFS a 540p, Things Betwixt">
  <img src="docs/images/ds1_rgcube_540p.jpg" width="49%" alt="DS1 a 540p en la Anbernic RG Cube">
  <img src="docs/images/ds1_mia3.jpg" width="49%" alt="DS1 en el Xiaomi Mi A3">
</p>
<p align="center"><sub>Poco X6 Pro (Mali-G615), Anbernic RG Cube (Mali-G57) y Xiaomi Mi A3 (Adreno 610). El overlay muestra FPS del juego, tiempo de fotograma, tiempo de GPU/CPU, resolución de render y de salida y el upscaler.</sub></p>

## Funciones

- **Código nativo, sin emulación de CPU** en los cuatro juegos.
- **Un launcher para los cuatro juegos** ("Fogueira"), en español, inglés y portugués: importación de juegos (carpeta,
  ISO, XEX e instalador del Disco 2 / DLC de DS2), selector de idioma por juego, **overlay no destructivo para
  traducción y doblaje** (importa ZIP o carpeta sin tocar los archivos originales), ajustes por juego,
  copia/restauración de partidas, logros, música en el launcher y navegación completa con mando.
- **Controles táctiles** pensados para estos juegos (ataque, defensa, parry, esquiva, Estus, fijar objetivo), un
  diseño minimalista que cambia solo entre menús y combate, y un editor de posición y tamaño dentro del juego.
- **Resolución**: 360p / 540p / 720p (por debajo de 720p el juego renderiza al 50 % / 75 %), 1440p y 4K.
- **Upscalers y AA**: bilinear, **AMD CAS**, **AMD FSR 1**, FXAA y FXAA Extreme. Aspecto: original 16:9 o estirado.
- **ZeroFG v1.1.0** (generación de fotogramas, modos *ReallyZero* y *Zero*), con backend de compatibilidad para Mali
  y el driver Qualcomm del sistema, y soporte para pantallas de 60, 90 y 120 Hz.
- **Límite de FPS** en DS2 (30 / 60 / ilimitado). La lógica de DS1 va fija a 30 FPS; usa ZeroFG para 60 en pantalla.
- **Drivers Vulkan**: driver del sistema, Turnip (Adreno) y PanVK (Mali), con comprobación de compatibilidad y
  vuelta automática al driver del sistema.
- **Valores por GPU**: perfil elegido según la GPU (gama de Adreno, Mali Valhall, Xclipse) y rutas específicas de
  Mali (pixel shaders en fp16, render targets R11G11B10, MSAA 2x → 1x, correcciones de driver).
- **Sonido en todos los juegos**, con el volumen del launcher y silencio en segundo plano.
- **Resolución dinámica (DRS)** en los juegos de Xbox 360 y control de calor en Dark Souls III.
- **Dark Souls III en portugués de Brasil**, con el cambio de idioma en la página del juego, y **actualización 1.03** instalada desde el launcher (`.PKG`).
- **Partidas de los cuatro juegos**: exportar e importar, con una carpeta tuya para cada juego, copia automática al salir, historial corto en
  Dark Souls de PC y sincronización opcional.
- **La versión correcta de cada juego**: la pestaña **Juegos** indica la edición, la región y el código de la copia que sirve.

## Requisitos

| | |
|---|---|
| Android | 11 o superior (API 30+), 64 bits (arm64-v8a) |
| GPU | Vulkan 1.1: Adreno 610+ (driver del sistema o Turnip), Mali-G57+ (Valhall). Dark Souls III pide una GPU más potente |
| RAM | 4 GB mínimo (Mi A3), 8 GB+ recomendado |
| Almacenamiento | ~4 GB (DS1) + ~7 GB (DS2 + DLC) + ~4 GB (DS1 de PC) + ~25 GB (DS3) libres |
| Archivos del juego | Tus copias: DS1 de Xbox 360, disco americano Rev 1 (Media ID `23025213`); DS2 Scholar of the First Sin de Xbox 360, americano, disco 1 (Media ID `458B3E06`) y disco 2 (Compatibility Pack); Dark Souls: Prepare to Die Edition de PC, de Steam en su última actualización (la Remastered no sirve); Dark Souls III: The Fire Fades Edition de PS4, europeo, `CUSA07439` (actualización 1.03 opcional) |

## Instalación

1. Descarga el APK más reciente en [Releases](https://github.com/dfdx047/Bonfire/releases) e instálalo.
2. Abre **Bonfire**, ve a **Juegos** e importa cada juego. El launcher acepta carpeta o ISO (Xbox 360), carpeta o ZIP (PC) y `.PKG` o carpeta (PS4), y avisa cuando la copia es de una revisión que no sirve.
3. Elige un perfil en **Gráficos** (el launcher sugiere uno para tu GPU) y pulsa **Iniciar**.

> [!NOTE]
> Cada versión se instala **directamente encima** de la anterior, con las mismas partidas y juegos.

## Rendimiento (v0.6.3)

Misma escena y misma partida en cada fila (zona inicial de cada juego), 60 s por ronda, con el perfil que sugiere el launcher. La
columna v0.6.2 se midió en el mismo banco de pruebas.

| Dispositivo | Juego | v0.6.2 | v0.6.3 |
|---|---|---:|---:|
| Retroid Pocket 5 (Adreno 650) | Dark Souls (Xbox 360), 720p | 24,7 | **30** |
| | Dark Souls II (Xbox 360), 720p | 30 | **30** |
| | Dark Souls (PC) | 41 | **56** |
| RG Cube (Mali-G57) | Dark Souls (Xbox 360), 360p | 16,5 | **30** |
| | Dark Souls II (Xbox 360), 360p | 20,3 | **23–25** |
| | Dark Souls (PC) | 36 | **36** |
| Xiaomi Mi A3 (Adreno 610) | Dark Souls (Xbox 360), 360p | 19,6 | **30** (1) |
| | Dark Souls II (Xbox 360), 360p | 19,9 | **22–24** |
| | Dark Souls (PC) | 5,9 | **11,7** |
| Poco X6 Pro (Mali-G615) | Dark Souls III, 360p | (2) | **29–30** |

(1) Velocidad normal del juego, con 15 imágenes nuevas por segundo: las demás son intermedias, hechas por el propio juego cuando la GPU
no alcanza. Las zonas más pesadas pueden quedar por debajo de estos números.

(2) Sin medida comparable de la v0.6.2 en esta escena. Medido en el Cementerio de Ceniza, con el perfil que el launcher elige para Mali. Dark Souls III
pide una GPU más potente que las del Mi A3 y la RG Cube.

## Hoja de ruta

**Hecho**
- [x] Recompilación estática de DS1 y DS2 SotFS para ARM64, ambos juegos llegan al gameplay.
- [x] Launcher unificado, 3 idiomas, importación de juegos, instalador del Disco 2 / DLC de DS2, copia de partidas, logros.
- [x] Selector de idioma por juego y overlay VFS no destructivo para mods de traducción y doblaje (DS1 y DS2).
- [x] Controles táctiles para estos juegos, soporte de mando, menú lateral dentro del juego.
- [x] Gestor de drivers Vulkan (Turnip / PanVK / sistema) con vuelta automática.
- [x] Resolución por debajo de 1x (360p / 540p), CAS, FSR 1, FXAA.
- [x] Generación de fotogramas ZeroFG v1.1.0 con backend de compatibilidad para Mali / Qualcomm.
- [x] Optimizaciones para Mali Valhall (fp16, R11G11B10, MSAA 2x → 1x, atajo `7e3`, correcciones de driver).
- [x] Franja negra / barra en el borde derecho a 540p y 360p corregidas en Mali y Adreno.
- [x] Cierres a 1440p / 4K al cargar el mundo corregidos en Mali (DS1 y DS2).
- [x] Dark Souls: Prepare to Die Edition (PC) y Dark Souls III (PS4) en la misma app.
- [x] Aviso de versión nueva con las notas en 3 idiomas y descarga del APK.
- [x] Dark Souls de PC con sonido.
- [x] Dark Souls III: actualización 1.03 desde el launcher, portugués de Brasil y cerca de 30 FPS en el Poco X6 Pro.
- [x] Exportar e importar partidas de los cuatro juegos.

**Siguiente**
- [ ] Dark Souls III: medir más zonas además del Cementerio de Ceniza y corregir el agua plana en el perfil ligero.
- [ ] **Renderizador nativo de Direct3D** en DS1 y DS2 de Xbox 360, sin emular la GPU de la consola (en estudio).
- [ ] **DS2 a 720p60 en móviles de gama media-alta** (clase Poco X6 Pro): reducir aún más el coste de draw calls / iluminación diferida en GPU y CPU.
- [ ] Corregir el lado izquierdo cortado en DS2 a 1440p y los detalles restantes (barra verde en DS1 a 360p, borde oscuro en DS1 a 720p).
- [ ] Pruebas en más dispositivos (Snapdragon 8 Gen 2/3/Elite, Exynos/Xclipse, Tensor).
- [ ] AFRC por hardware en Mali Valhall v10+ (G615 / G715 / G720).
- [ ] Widescreen (más escena en pantallas más anchas que 16:9).

## Compilar

El SDK no forma parte de este repositorio: `tools/setup-sdk.sh` descarga el ReXGlue SDK en el commit fijado y
`tools/apply-sdk-patches.sh` aplica los parches Android de [`patches/`](patches). Después ejecuta el generador de código
una vez con tus propios `default.xex` (`tools/codegen.sh`) y compila:

```bash
bash tools/setup-sdk.sh
bash tools/codegen.sh            # necesita tus archivos del juego en assets/
./gradlew assembleDebug -Pds.buildDs2=true
```

Notas técnicas (portugués): [docs/TECHNICAL.pt-BR.md](docs/TECHNICAL.pt-BR.md), [PROGRESS.md](PROGRESS.md).

## Créditos

- [ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk) (iExplosiveRage) y el proyecto Xenia — runtime, kernel y GPU Xenos.
- Ports Dragon Fury / Dragon Burst / Zandatsu — base Android y trabajo de Mali reutilizados aquí.
- [darksouls-odin-lite](https://github.com/baey825-gif/darksouls-odin-lite) (baey825-gif, GPL-3.0): motor de sonido de Dark Souls de PC.
- [ds2-sotfs-recomp](https://github.com/Lazaer-YZY/ds2-sotfs-recomp) (GPL-3.0): esperas de la GPU en DS2 y giro de la imagen al presentar.
- [DXVK](https://github.com/doitsujin/dxvk) (zlib): Direct3D de Dark Souls de PC sobre Vulkan.
- AMD FidelityFX (CAS, FSR 1), ZeroFG, libadrenotools, Mesa Turnip y PanVK.

## Cómo dar crédito

Si haces fork, redistribuyes o reutilizas código escrito por **DFD (dfdx047)** en Bonfire, conserva [LICENSE](LICENSE), [NOTICE](NOTICE), los encabezados de copyright/SPDX en los archivos de autoría de **DFD (dfdx047)** y la atribución en la pantalla **Acerca de** (término adicional de la **Sección 7(b)** de la GPLv3 solo para la parte de DFD (dfdx047) — consulta [NOTICE](NOTICE)), acreditando a **DFD (dfdx047)** ([https://github.com/dfdx047/Bonfire](https://github.com/dfdx047/Bonfire)) junto con los proyectos de terceros.

## Licencia

Bonfire se distribuye bajo la **GNU General Public License v3.0** ([LICENSE](LICENSE)). El ReXGlue SDK (BSD-3-Clause, derivado de Xenia), DXVK (zlib) y los demás componentes de terceros conservan sus propias licencias. El código adaptado de ds2-sotfs-recomp / ds3-recomp (GPL-3.0) y de gow3_android_daedalus_fork / tlou-remastered-android (GPL-2.0-or-later) se usa bajo GPL-3.0. No se incluye ningún archivo de los juegos: necesitas tu propia copia.

Hecho por **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
