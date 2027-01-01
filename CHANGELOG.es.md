# Changelog

[English](CHANGELOG.md) · [Português](CHANGELOG.pt-BR.md) · **Español**

## v0.6.3 (01/01/2027) — Sonido en Dark Souls de PC, imagen completa en Dark Souls de Xbox 360 y más rendimiento en Mali

**Descarga:** `Bonfire-v0.6.3.apk` (`versionCode 17`, Android 11+, ARM de 64 bits). Se instala sobre la `v0.6.2` y conserva tus partidas y juegos.

### Novedades
- **Dark Souls (PC) con sonido:** música, ambiente, golpes y menús, con el volumen del launcher y silencio en segundo plano. El motor de sonido viene del trabajo de [baey825-gif](https://github.com/baey825-gif/darksouls-odin-lite) (GPL-3.0).
- **Dark Souls (Xbox 360) más rápido:** fuera de las Adreno de entrada, cada cuadro se dibujaba en tres partes; ahora se dibuja una sola vez, con la misma imagen. En Mali y en las Adreno de entrada, la GPU también empieza la escena antes. Velocidad del juego en la misma escena (30 es la normal): RG Cube 16,5 → 30, Retroid Pocket 5 24,7 → 30, Mi A3 19,6 → 30. En el Mi A3, la mitad de los cuadros es un intermedio hecho por el propio juego (15 imágenes nuevas por segundo; antes, 9,8).
- **Dark Souls II (Xbox 360) más rápido:** la GPU lee ahora los vértices directamente, sin conversión en el shader; el primer juego también gana. Misma escena: RG Cube 20,3 → 23,7 FPS, Mi A3 19,9 → cerca de 23. Se trajo de [DragonBlast](https://github.com/dfdx047/DragonBlast) (GPL-3.0).
- **Teléfonos con la pantalla girada (Adreno de entrada):** el juego entrega la imagen ya girada y Android deja de gastar GPU para rotarla.
- **Menos objetos que aparecen tarde:** en el primer inicio, la app compila durante la carga y los menús los shaders que se sabe que el juego usa. El APK no lleva código del juego, solo la lista.
- **Captura de cuadros (`.dfc`)** en el menú del juego, pestaña Sesión. La última captura va en el paquete de registros.
- **Quitar o reimportar Dark Souls de PC ya no borra la partida:** el juego la guardaba fuera de la carpeta que el launcher conserva, exporta y sincroniza, así que restaurar una copia tampoco tenía efecto. La partida cambia de lugar sola la primera vez que se abre.
- **Partidas de Dark Souls de PC protegidas:** cada guardado completo tiene una copia y un historial corto, y una partida cortada vuelve a la última copia buena al abrir.
- **Actualización 1.03 de Dark Souls III desde el lanzador:** elige el `.PKG` de la actualización en Juegos > Dark Souls III. Queda junto al juego sin cambiar sus archivos, y se puede desactivar o quitar. El APK incluye el código de las versiones 1.00 y 1.03.
- **Dark Souls III en portugués de Brasil:** textos, objetos, diálogos y menús, traducidos para Bonfire. El idioma se cambia en la página del juego. Los archivos del juego no cambian.
- **Partidas de todos los juegos:** Más > Partidas exporta e importa el progreso de cada juego, con una carpeta tuya para cada uno y copia automática al salir, si quieres. Antes de importar se guardan las partidas actuales.
- **Dark Souls III más rápido en Mali:** en el Poco X6 Pro la misma escena pasó de 13,7 a unos 29 FPS: lo que queda oculto tras el escenario ya no se dibuja y los modelos lejanos son más ligeros. Las ramas finas muy lejanas pueden desaparecer. Medido en el Cementerio de Ceniza; las zonas más pesadas pueden ir por debajo.
- **Qué versión de cada juego necesitas:** la página de cada juego, en la pestaña Juegos, indica la edición, la región y el código exactos de la copia que sirve.
- **Dark Souls III más frío:** el límite de FPS baja por escalones cuando el dispositivo se calienta y vuelve cuando se enfría. Hay una opción de 40 FPS en las pantallas que la admiten.

### Correcciones (Issues y Comunidad)
- **Partidas y Station-Z:** el envío a la nube ocurría al abrir el juego, no al salir. Ahora ocurre al salir.
- **Cierre raro de Dark Souls III al entrar en el mundo:** en dispositivos más lentos, dos partes del propio juego podían escribir a la vez en el mismo bloque de comandos de la GPU.
- **Instalación de Dark Souls III:** cambiar de pestaña ya no cancela ni repite la extracción; las copias de ISO y DLC cortadas dan error en vez de parecer completas.
- **Dark Souls III abierto con la pantalla bloqueada o en vertical:** el juego se detenía en un rectángulo estrecho. Ahora espera a la pantalla.
- **Teclado:** ya no tapa el campo de texto en Dark Souls III ni en Dark Souls de PC.
- **Editor de controles:** cambiar de diseño ya no descarta tus cambios.
- **Drivers:** un paquete malo con el mismo nombre ya no borra el driver que funcionaba.
- **Dark Souls (Xbox 360) con un paquete de traducción completo:** los paquetes que traen los archivos `dvdbnd` enteros también cambiaban las reglas del juego por las de otra revisión: el jefe del Asilo no daba la llave y la hoguera no tenía "subir de nivel". Ahora solo se usan los textos, las voces y las películas del paquete.
- **Importar una ISO:** una ISO correcta podía ser rechazada con el almacenamiento ocupado por otra copia. Ahora la app lo intenta de nuevo antes de rechazarla.
- **Franja azul u oscura al final de la imagen (#24):** por debajo del 100% de resolución, Dark Souls de Xbox 360 perdía las últimas líneas; al 100%, algunas GPU mostraban una franja oscura.
- **Imagen encogida o parpadeante con la resolución automática (#24):** cuando Dark Souls de Xbox 360 repetía un cuadro, la copia salía en la escala equivocada. En el Mi A3, 12 de 26 capturas mal antes; ninguna después.
- **Dark Souls II con la imagen correcta (Xbox 360):** sombras en su sitio, luz completa con el driver de Qualcomm, luz de luna que ya no sale naranja en algunas aperturas, personaje que ya no se ve negro, y sin la línea clara a la derecha ni la franja borrosa abajo. Comprobado cuadro a cuadro contra el dibujo sin atajos.
- **Sombras de Dark Souls (Xbox 360):** algunas copias guardaban la mitad de la profundidad y algunas sombras salían mal.
- **Cierre poco frecuente al compilar shaders (Xbox 360):** dos hilos podían preparar el mismo shader a la vez.
- **Pantalla negra al abrir Dark Souls (PC) en Adreno:** en la Retroid Pocket 5 ocurría en 28 de 51 aperturas; tras la corrección, en ninguna de 12.
- **Otra revisión del disco (#19, #26):** la app reconoce las revisiones que nunca abren, dice qué Media ID sirve y ya no abre una pantalla negra. Las copias distintas con el mismo código ya no muestran aviso.
- **Dark Souls (PC) (#26, #27):** un error de script ya no cierra el juego; corregidos los brillos azules en las paredes mojadas; volver del segundo plano ya no lo bloquea; si no abre, la pantalla explica por qué; todos los cuadros dibujados llegan a la pantalla (Mi A3: de 5,9 a 11,7 FPS).
- **Reloj de la GPU atascado (Adreno):** después de un juego de Xbox 360, la GPU podía quedarse en el reloj mínimo y ralentizar el juego siguiente.
- **Dark Souls III (#22, #28):** usa el driver elegido en la pestaña Drivers; rechaza antes de extraer un paquete de versión no compatible e indica las aceptadas; registra el pipeline que cierra el driver de Mali y evita repetirlo; perfil propio para Adreno 610/618/619.
- **Cambiar de driver ya no borra las cachés de shaders (#8):** cada driver tiene la suya.
- **Modo seguro (#8):** ya no desactiva las optimizaciones para siempre.
- **GPU que deja de responder:** la app cierra el juego con un informe y abre la siguiente sesión, una sola vez, en un perfil seguro.
- **Launcher (#8):** ya no gasta procesador con el juego abierto ni deshace los cambios hechos en el menú del juego.
- **Dark Souls (PC) a 30 FPS (#27):** el juego gastaba casi un núcleo entero esperando el siguiente cuadro; ahora gasta la mitad (Retroid Pocket 5: 86% → 48%).
- **Bloques azules con el driver PanVK (#8):** corregidos en las Mali G57, G68, G77 y G78.
- **GPU por debajo del mínimo (#25):** aviso antes de iniciar. Dark Souls III también avisa en Adreno 610 y Mali-G57, donde se probó y no es jugable.
- **Launcher en pantallas estrechas y cuadradas:** los títulos y el menú ya no salen cortados.

---

## v0.6.2 (17/12/2026) — Hotfix: Blindaje de Release y Motor DS3, Logros DS3, Notificación de Actualización, ADPF en Todos los Juegos y Correcciones

**Descarga:** `Bonfire-v0.6.2.apk` (175 MB, `versionCode 16`, Android 11+, ARM64). **Se instala directamente encima de `v0.6.1` o anteriores** (mismo paquete `com.dfdx047.bonfire` y misma firma — tus partidas y juegos se conservan).

### Novedades
- **Dark Souls III (PS4) — `libbbaot.so` y Extractor de `.PKG` integrados en el APK:** ahora solo necesitas el **`.PKG` (fPKG)** o la carpeta extraída de Dark Souls III. Tanto el código nativo recompilado (`libbbaot.so` ARMv8.0-A universal) como el extractor nativo de `.PKG` PS4 (`libpkgtool.so`, con soporte para juego base, actualización y DLC + progreso en bytes + cancelación) ya vienen incluidos en el APK.
- **Logros (Trofeos PS4) de Dark Souls III:** catálogo completo de los **43 trofeos oficiales** en PT-BR/EN/ES (1350 pts + Platino automático), extracción automática de los iconos oficiales desde `sce_sys/trophy/trophy00.trp` del usuario, aviso in-game al desbloquear, filtro **DS3** en la pestaña de Logros y sincronización con **Station-Z Cloud** (`conquistas.json`).
- **ADPF (Android Dynamic Performance Framework) en los 4 juegos:** `PerformanceHintManager.Session`, `GameManager.setGameState` y monitor térmico integrados en **DS1 Xbox, DS2 Xbox, DS1 PC y DS3 PS4** para mayor estabilidad de frame-time en Adreno y Mali.
- **Notificación Android de nueva versión + auditoría del actualizador:** canal dedicado (`bonfire_updates`) con soporte para `POST_NOTIFICATIONS` en Android 13+; al tocarla abre el diálogo de actualización. Corregido el lector trilingüe de notas de versión en el actualizador.
- **Verificación automática de Release (`verifyReleaseEngines`):** cada compilación Release ahora exige y audita automáticamente todos los motores y recompilados empaquetados (DS1 Xbox, DS2 Xbox, DS1 PC + DXVK, DS3 + `libbbaot.so` + `libpkgtool.so` + `libc++_bbrt.so` + `libVkLayer_bonfire_mali.so` + drivers Turnip).

### Correcciones (Issues y Comunidad)
- **Dark Souls (PC) — Teclado para el nombre del personaje (#21):** botón discreto **⌨** en los menús de DS1 PC (se oculta automáticamente en 3D) que abre un diálogo nativo de Android con teclado virtual automático, inyección Win32 + DirectInput8 y botón **Enviar ESC**.
- **Cambio de driver y Mali-G68 (#8):** limpieza automática de `cache/shaders/shareable` (`.xsh`/`.vk.xpso`) al cambiar de driver para evitar cierres en `libGLES_mali.so` (conservando las cachés por driver).
- **TOML de solo lectura (#8):** `GameConfig.save()` protegido con `runCatching` para evitar cierres por `EACCES` al iniciar.
- **ZeroFG en Vulkan < 1.3 (#8):** aviso visual explícito en Rendimiento cuando el driver del sistema no soporta Vulkan 1.3.
- **Importación ZIP de DS1 PC:** mensaje claro y traducido cuando un `.zip` usa un método de compresión no compatible (distinto de DEFLATE).

---

## v0.6.1 (17/12/2026) — Dark Souls III (PS4), Dark Souls (PC / DXVK), DRS, ZeroFG, Station-Z Cloud y grandes correcciones

**Descarga:** `Bonfire-v0.6.1.apk` (123 MB, `versionCode 15`, Android 11+, ARM64). **Se instala directamente encima de `Bonfire-v0.4.5.apk`** (mismo paquete `com.dfdx047.bonfire` y misma firma — no hace falta desinstalar, tus partidas y juegos se conservan).

<p align="center">
  <img src="docs/screenshots/v0.6.1/01-home-fogueira.jpg" width="49%" alt="Inicio de Bonfire con DS1, DS2 y DS3">
  <img src="docs/screenshots/v0.6.1/02-graficos-pc-dxvk.jpg" width="49%" alt="Gráficos PC (DXVK + Vulkan)">
</p>
<p align="center">
  <img src="docs/screenshots/v0.6.1/03-jogos-verificacao.jpg" width="49%" alt="Pestaña Juegos con DS1, DS1 PC, DS2, DS3 y Media ID">
  <img src="docs/screenshots/v0.6.1/04-graficos-drs-zerofg.jpg" width="49%" alt="ZeroFG, resolución interna 1080p y DRS">
</p>

### Dark Souls III (PS4, integrado en Bonfire)
- **Runtime DS3 integrado (`:ds3`):** ejecuta Dark Souls III (PS4 `CUSA07439` / `CUSA03388` / `CUSA03365`) directamente desde Bonfire con tu propio dump y `libbbaot.so`, controles táctiles PS4, menú lateral y cierre limpio (0 procesos huérfanos).
- **Soporte Adreno y Mali:** drivers Turnip incluidos (Gen8 V39-patched y v27.0.0-R3) para Adreno + capa Vulkan Mali (`libVkLayer_bonfire_mali.so`) y perfil `MALI_LOW` (validado a **1080p60** en AYN Odin 3 y **20–21 FPS** en 3D en Poco X6 Pro / Mali-G615).
- **Validación de dump, DLCs y AOT:** detecta `sce_module/`, DLC1 (*Ashes of Ariandel*) y DLC2 (*The Ringed City*), avisa discrepancias de hash AOT e incluye `Português (BR)` (`17`) en el selector de idioma de DS3 (para dumps `CUSA03388`).

### Dark Souls: Prepare to Die Edition (PC / DFDRecomp + DXVK)
- **Soporte nativo para DS1 PC:** recompilación estática + selección automática de DXVK (`DXVK 2.7.1` en Vulkan 1.3 + `maintenance5`, `dxvk-native 1.9.2b` en Vulkan 1.1 / Adreno 610 / Mali-G57). Validado en 3D a **45–52 FPS** (720p) en Retroid Pocket 5 y **30 FPS** (450p) en Xiaomi Mi A3.
- **Traducción PT-BR integrada, menú Gráficos PC y salida limpia:** pestaña dedicada **Gráficos (PC)** en el launcher y menú lateral (450p–1080p, 30/60/Libre, AA, Motion Blur, VSync, FrameGen DXVK, FP16, log de depuración), `WM_QUIT` + `Volver a la Hoguera` con `Salir del juego` automático (sin aviso de salida incorrecta ni pantalla negra al relanzar), teclado Android y protección de la carpeta `saves/`.

### Dark Souls 1 & Dark Souls II (Xbox 360)
- **1080p real en DS1 Xbox (`960×540 @ 2x`), Resolución Dinámica (DRS `360p ↔ 720p`) y ZeroFG** (Rendimiento / Equilibrado / Calidad, `2×` / `4×`).
- **Traducción PT-BR integrada en DS1 Xbox**, traducción asíncrona de shaders en DS2 y **0 underruns de audio**.
- **Correcciones de iluminación/alpha/banding en Mali (#5, #11):** desactivados `swordman_ps_fp16`, `render_target_7e3_as_r11g11b10` y `souls_host_2x_as_1x` en Mali (validado en Poco X6 Pro en DS1 a **30 FPS** y DS2 Ver. 1.10 + DLC a **29–30 FPS**, **0 underruns**).

### Station-Z Cloud Saves y Logros
- **Integración auditada (`:stationz-cloud`):** sincroniza partidas de los 4 juegos (excluyendo cachés y el DLC de 1,1 GB de DS2) y exporta logros de DS1/DS2 (`conquistas.json` + iconos locales) con pie opcional en el aviso y fusión sin pérdida de logros al restaurar. Sin efecto si Station-Z no está instalado.

### Launcher, Importación y Correcciones
- **Nueva pantalla de inicio con 3 portadas** (DS1 / DS2 / DS3), subtítulo dinámico `Port de PC (DXVK)`, barra inferior adaptable en vertical y selector `DS3` en **Juegos**.
- **Validación de revisión y Media ID (#16, #19, PR #20):** compara SHA-1 completo, muestra `Title ID`, `Media ID` (`23025213` DS1 / `458B3E06` DS2) y `XEX SHA-1` en **Juegos**, avisa en logs y muestra confirmación no bloqueante antes de iniciar. También valida cabeceras ZIP y STFS Title ID (`0x465307E4`) del DLC de DS2.
- **Correcciones de issues:** overlay/ventana libre en Samsung DeX (#14), cierre por ripple en el menú lateral (#8), descarga completa del driver Vulkan alternativo al volver al driver del sistema (#8), deduplicación de claves en `TomlLite` (#8), rutas reales en `SaveManager` y reducción del flood de logs (#10).

### Limitaciones conocidas
- **Audio de DS1 PC:** aún en stub (sin sonido in-game por ahora).
- **DS1/DS2 Xbox 360:** compatibles solo con la revisión base recompilada (`Media ID 23025213` / `458B3E06`).

---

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
