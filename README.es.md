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

**Bonfire** ejecuta las versiones de Xbox 360 de **DS1** y **DS2: Scholar of the First Sin** de forma nativa en
Android. El código PowerPC de los juegos se **recompiló estáticamente** a C++ y se compiló para ARM64 sobre el
[ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk): no hay CPU emulada, cada juego corre como una biblioteca
nativa dentro de una app de Android. La imagen sale por Vulkan (driver del sistema de Adreno, Turnip o Mali), con un
launcher hecho para móviles y portátiles, controles táctiles pensados para estos juegos, soporte de mando, upscalers
y generación de fotogramas.

> [!IMPORTANT]
> Proyecto de fans, sin relación con FromSoftware ni Bandai Namco. Todas las marcas pertenecen a sus dueños.
> **La app no incluye ningún archivo de los juegos.** Necesitas tu propia copia legal de los juegos de Xbox 360
> (disco 1 de DS2 SotFS y, opcionalmente, el DLC Compatibility Pack), importada desde el launcher.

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

- **Código nativo, sin emulación de CPU**: recompilación estática (PowerPC → C++23 → ARM64) de los ejecutables de ambos juegos.
- **Un launcher para los dos juegos** ("Fogueira"), en español, inglés y portugués: importación de juegos (carpeta,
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

## Requisitos

| | |
|---|---|
| Android | 11 o superior (API 30+), 64 bits (arm64-v8a) |
| GPU | Vulkan: Adreno 6xx+ (driver del sistema o Turnip), Mali-G57+ (Valhall) |
| RAM | 4 GB mínimo (Mi A3), 8 GB+ recomendado |
| Almacenamiento | ~3 GB (DS1) + ~6 GB (DS2 + DLC) libres |
| Archivos del juego | Tus copias de Xbox 360 (DS1, disco 1 de DS2 SotFS, DLC Compatibility Pack opcional) |

## Instalación

1. Descarga `Bonfire-v0.4.5.apk` desde [Releases](https://github.com/dfdx047/Bonfire/releases) e instálalo.
2. Abre **Bonfire**, ve a **Juegos** e importa cada juego (carpeta o ISO). El Disco 2 / DLC de DS2 y los paquetes opcionales de traducción/doblaje se importan en la misma pantalla.
3. Elige un perfil en **Gráficos** (el launcher sugiere uno para tu GPU) y pulsa **Iniciar**.

> [!NOTE]
> `Bonfire-v0.4.5.apk` se instala **directamente encima** de `v0.4.3`+ (`com.dfdx047.bonfire`), conservando partidas y juegos.
> Si actualizas desde versiones antiguas (`com.dfdx047.darksouls`), mueve o importa una vez tus archivos a
> `Android/data/com.dfdx047.bonfire/files`.

## Rendimiento (v0.4.5)

Medido dentro del juego (mundo 3D, cámara en movimiento) con el benchmark integrado: FPS medio en 5 s y tiempo de GPU por fotograma.

### Poco X6 Pro (Dimensity 8300 Ultra, Mali-G615 MC6, driver r44p1, Android 16, 120 Hz)

**DS1**

| Resolución | Upscaler / AA | FPS | GPU ms | Notas |
|---|---|---:|---:|---|
| 360p (50 %) | bilinear | **30,0** | 14,5 | estable |
| 540p (75 %) | CAS / bilinear / FSR / FXAA / FXAA Extreme / estirado | **30,0** | 18,4–18,6 | estable, sin artefactos |
| 720p (100 %) | CAS / FSR / FXAA / estirado | **30,0** | 24–27 | estable (también validado con overlay PT-BR + doblaje) |
| 720p + ZeroFG ReallyZero | CAS | 27,7 → **~55 en pantalla** | 21–27 | 0 fotogramas generados perdidos |
| 720p + ZeroFG Zero | CAS | 26,4 → **~52 en pantalla** | 25 | |
| 1440p (2x) | CAS / FSR | estable | — | **cierre corregido en v0.4.5** (validado 2x en juego) |
| 4K (3x) | CAS / FSR | 15,0 | 64 | limitado por la GPU, **0 cierres** |
| 720p modo GPU seguro | CAS | 10,6 | 67 | solo para depuración |

**DS2 SotFS** (Things Betwixt)

| Resolución | Límite de FPS | FPS | GPU ms | Notas |
|---|---|---:|---:|---|
| 360p (50 %) | 30 / 60 | 29,6 / **39,3** | 23–25 | |
| 540p (75 %) | 30 / 60 / ilimitado | 22,5–29,5 | 31–35 | limitado por la GPU |
| 720p (100 %) | 30 / 60 | **31,2 media (31,9 med)** | 31–32 | antes 27–28 FPS en 0.4.3 (atajo `7e3` = 0,00 ms en subidas de textura) |
| 1440p (2x) | 30 | 7,8 | 128 | **0 cierres**; el lado izquierdo de la imagen sale cortado |
| 4K (3x) | 30 | 7,8 | 128 | **cierre corregido en v0.4.5** (entra al gameplay, limitado por la GPU) |

El audio tuvo **0 underruns** en todas las pruebas. En Mali-G615, DS2 a 720p nativo ronda ~31–32 FPS (32,1 ms/fotograma); activa **ZeroFG** para 60 FPS en pantalla.

### Snapdragon 8s Gen 4 / Adreno 825 (Poco F7 y Xiaomi `25097RP43G`, driver del sistema)

Los logs de la comunidad confirman **DS1** y **DS2** a **1440p (2x) / 30 FPS** con el driver del sistema Qualcomm sin cierres. En Adreno 825 usa el **driver del sistema** (los builds experimentales de Turnip a8xx pueden causar `VK_ERROR_DEVICE_LOST`).

### Anbernic RG Cube (Unisoc T820, Mali-G57 MC4, Android 13) y Xiaomi Mi A3 (Adreno 610)

DS1 a 360p, 540p y 720p (optimizado y modo GPU seguro) se comprobó tras las correcciones de la 0.4.3: la franja negra
vertical y la barra negra del borde derecho desaparecieron. DS1 va a 26–31 FPS en la RG Cube a 540p/720p.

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

**Siguiente**
- [ ] **Auto-updater dentro de la app** con vista previa del changelog en los 3 idiomas (ES / PT-BR / EN) y descarga/instalación directa del APK.
- [ ] **DS2 a 720p60 en móviles de gama media-alta** (clase Poco X6 Pro): reducir aún más el coste de draw calls / iluminación diferida en GPU y CPU.
- [ ] Soporte nativo para el ejecutable **Dark Souls: Prepare To Die Edition** (`default.xex`) junto al DS1 base.
- [ ] Corregir el lado izquierdo cortado en DS2 a 1440p y los detalles restantes (barra verde en DS1 a 360p, borde oscuro en DS1 a 720p).
- [ ] AFRC por hardware en Mali Valhall v10+ (G615 / G715 / G720).
- [ ] Pruebas en más dispositivos (Snapdragon 8 Gen 2/3/Elite, Exynos/Xclipse, Tensor).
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
- AMD FidelityFX (CAS, FSR 1), ZeroFG, libadrenotools, Mesa Turnip y PanVK.

## Cómo dar crédito

Si haces fork, redistribuyes o reutilizas código escrito por **DFD (dfdx047)** en Bonfire, conserva [LICENSE](LICENSE), [NOTICE](NOTICE), los encabezados de copyright/SPDX en los archivos de autoría de **DFD (dfdx047)** y la atribución en la pantalla **Acerca de** (término adicional de la **Sección 7(b)** de la GPLv3 solo para la parte de DFD (dfdx047) — consulta [NOTICE](NOTICE)), acreditando a **DFD (dfdx047)** ([https://github.com/dfdx047/Bonfire](https://github.com/dfdx047/Bonfire)) junto con los proyectos de terceros.

## Licencia

Bonfire se distribuye bajo la **GNU General Public License v3.0** ([LICENSE](LICENSE)). El ReXGlue SDK (BSD-3-Clause, derivado de Xenia), DXVK (zlib) y los demás componentes de terceros conservan sus propias licencias. El código adaptado de ds2-sotfs-recomp / ds3-recomp (GPL-3.0) y de gow3_android_daedalus_fork / tlou-remastered-android (GPL-2.0-or-later) se usa bajo GPL-3.0. No se incluye ningún archivo de los juegos: necesitas tu propia copia.

Hecho por **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
