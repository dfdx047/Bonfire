# Changelog

[English](CHANGELOG.md) · [Português](CHANGELOG.pt-BR.md) · **Español**

## v0.4.5 (04/12/2026) — corrección de cierres en 1440p/4K, overlay de traducción/doblaje y DS2 720p más rápido

**Descarga:** `Bonfire-v0.4.5.apk` (Android 11+, ARM de 64 bits). **Se instala directamente encima de `Bonfire-v0.4.3.apk`** (mismo paquete `com.dfdx047.bonfire` y misma firma — no hace falta desinstalar, tus partidas y juegos se conservan).

<p align="center">
  <img src="docs/images/ds1_ptbr_overlay.jpg" width="49%" alt="DS1 ejecutándose con overlay de traducción + doblaje PT-BR">
  <img src="docs/images/ds2_poco_720p_v045.jpg" width="49%" alt="DS2 SotFS a 720p en el Poco X6 Pro (v0.4.5)">
</p>
<p align="center">
  <img src="docs/images/launcher_ptbr_overlay.jpg" width="26%" alt="Selector de idioma y overlay de traducción/doblaje en el Launcher">
</p>

### Correcciones
- **Cierres en 1440p y 4K corregidos en Mali (DS1 y DS2)**: solucionado el cierre al cargar el mundo a 2x / 3x en Mali (además de un null-check de `pixel_shader` en pasadas depth-only). Validado en 5 pruebas consecutivas en el Poco X6 Pro (`DS1 1440p` x2, `DS1 4K`, `DS2 1440p`, `DS2 4K`) sin ningún cierre.
- **Backtrace nativo en los logs**: los fallos nativos ahora registran la señal y la pila de llamadas completa.
- **Corrección para Turnip (Adreno 7xx/8xx)**: desactivado `swordman_skip_memory_turnip` por defecto para escribir siempre la memoria del guest en los resolves con Turnip (evitando `VK_ERROR_DEVICE_LOST` / fallos de GPU en Turnip).
- **Diseño del selector de idioma corregido** en la pestaña **Juegos**, evitando que etiquetas largas aplasten el título.

### Novedades
- **Overlay no destructivo de traducción y doblaje (DS1 y DS2)**: nueva capa de overlay en el VFS (`mods/<juego>/ptbr`) montada sobre `game:` sin modificar ni sobrescribir los archivos originales del disco ni los demás idiomas (`default.xex` siempre queda protegido). Importa cualquier mod de traducción/doblaje de Xbox 360 mediante **Importar ZIP** o **Importar carpeta** (las carpetas anidadas de la comunidad se alinean automáticamente) y actívalo o desactívalo en cualquier momento desde **Juegos**. Probado en vivo en el Poco X6 Pro con Dark Souls 1 Traducción + Doblaje PT-BR v1.3.
- **Selector de idioma del juego** por título en **Juegos** (`Automático`, `Português`, `English`, `Español`, `Français`, `Deutsch`, `Italiano`, `Polski`, `Русский`, `日本語`).
- **Botón de importación del Disco 2 / DLC de DS2** directamente en **Juegos** (importa el Compatibility Pack / paquetes STFS sin copiar archivos a mano).

### Rendimiento
- **DS2 a 720p en Poco X6 Pro (Mali-G615)**: el atajo `7e3 → A2B10G10R10` elimina las subidas de textura a 720p (`0,00 ms`, iluminación limpia) y `dbz3_render_into_texture` ya se activa en los quads de posprocesado de DS2. En el Poco X6 Pro sube de **27–28 FPS → 31,2 FPS de media (31,9 FPS mediana, 32,1 ms)**.
- **Adreno 825 (Snapdragon 8s Gen 4)**: DS1 y DS2 validados a **1440p / 30 FPS** con el driver del sistema Qualcomm (evita `Turnip_v27.0.0-R3` experimental en a8xx por `VK_ERROR_DEVICE_LOST` en KGSL).

### Problemas conocidos
- DS2 a 1440p: el lado izquierdo de la imagen sale cortado.
- DS1 a 360p: pequeña barra verde en la esquina inferior izquierda. DS1 a 720p: franja oscura fina en el borde derecho.
- DS2 a 720p nativo en Mali-G615 ronda los ~31–32 FPS; activa **ZeroFG** en Gráficos para 60 FPS en pantalla.

---

## v0.4.3 (03/12/2026) — primera versión pública como Bonfire

**Descarga:** `Bonfire-v0.4.3.apk` (Android 11+, ARM de 64 bits). Probada en Poco X6 Pro (Mali-G615), Anbernic RG
Cube (Mali-G57) y Xiaomi Mi A3 (Adreno 610).

### Nuevo nombre: Bonfire

- El proyecto, la app y el paquete ahora se llaman **Bonfire** (`com.dfdx047.bonfire`).
- Esta versión se instala **junto a** las versiones de prueba anteriores (`com.dfdx047.darksouls`), no encima. Los
  archivos de los juegos y las partidas ahora están en `Android/data/com.dfdx047.bonfire/files`: muévelos o vuelve a
  importarlos una vez.

### Correcciones

- **Franja negra / barra negra a 540p y 360p** (más visible en la Anbernic RG Cube, también en Adreno): una franja
  negra vertical en el centro de la imagen y una barra negra en el borde derecho con `draw_resolution_percent` al
  50 % / 75 %. Causa: el juego limpia su buffer de iluminación de 512x360 en dos partes que, por debajo de 1x, terminan
  en mitad de un tile de la EDRAM; tres puntos (transferencias color↔profundidad, volcado de profundidad para resolves
  de color y la comprobación de "transferencias sobrescritas") trabajaban en coordenadas sin escalar. Corregido en los
  tres, y se mantiene la copia color→profundidad correspondiente en la ruta de render targets directos cuando la
  resolución es reducida. 720p no cambia.
- **DS2 a 720p más rápido**: sus cuatro buffers 1280x720 ahora usan el atajo resolve → textura (la memoria del guest se
  sigue escribiendo), en lugar de volver a subirse en cada fotograma. Poco X6 Pro: **23 → 27–28 FPS**, GPU
  **41,5 → 34 ms** por fotograma.

### Incluido desde las últimas versiones de prueba (0.4.0 – 0.4.2)

- Pantalla de logros y avisos de logros dentro del juego.
- Música y efectos de sonido en el launcher (se pueden desactivar), navegación completa con mando en el launcher.
- Menú lateral dentro del juego (gráficos, controles, sesión) y diseño táctil minimalista que cambia entre menús y combate.
- Límite de FPS real en DS2 (30 / 60 / ilimitado) y generación de fotogramas ZeroFG v1.1.0 con backend de
  compatibilidad para Mali y el driver Qualcomm del sistema; cadencia correcta en pantallas de 60/90/120 Hz.
- Instalador automático del DLC STFS de DS2 (Compatibility Pack) y 46 correcciones de llamadas indirectas en DS2.
- Optimizaciones para Mali Valhall (pixel shaders fp16, render targets R11G11B10, MSAA 2x → 1x, correcciones de
  driver) y render targets directos selectivos en DS2.
- Corregido el cierre al cambiar de driver Vulkan, comprobación de compatibilidad y vuelta automática al driver del sistema.
- Menos tirones (pool de texturas reservado al inicio), audio con buffers de 10 ms, núcleo principal fijado, salida limpia.

### Problemas conocidos

- 1440p y 4K pueden **cerrarse al cargar el mundo** en Mali (DS1 a 1440p, DS2 a 4K en el Poco X6 Pro).
- DS2 a 1440p: el lado izquierdo de la imagen sale cortado.
- DS1 a 360p: pequeña barra verde en la esquina inferior izquierda. DS1 a 720p: franja oscura fina en el borde derecho.
- DS2 está limitado por GPU y CPU en móviles de gama media-alta (Poco X6 Pro: 27–28 FPS a 720p). 720p60 está en la hoja de ruta.
