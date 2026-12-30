# DarkSoulsAndroid — Documentação Completa do Projeto

Port nativo para Android (ARM64) de **Dark Souls** e **Dark Souls II: Scholar of the First Sin** (versões de Xbox 360), construído por **recompilação estática PowerPC → C++23** sobre o **ReXGlue SDK v0.10.0**, renderização **Vulkan** com suporte a drivers customizados (`libadrenotools`), **SDL3** e um launcher unificado em **Jetpack Compose** chamado **"Fogueira"**.

---

## Sumário

1. [Visão Geral e Especificações](#1-visão-geral-e-especificações)
2. [Estado Atual e Diagnóstico de Performance](#2-estado-atual-e-diagnóstico-de-performance)
3. [Jogos-Alvo e Entradas Fixadas (`assets/`)](#3-jogos-alvo-e-entradas-fixadas-assets)
4. [Estrutura Completa de Pastas e Arquivos](#4-estrutura-completa-de-pastas-e-arquivos)
5. [Arquitetura do Sistema](#5-arquitetura-do-sistema)
6. [Aplicativo Android e Launcher "Fogueira" (`app/`)](#6-aplicativo-android-e-launcher-fogueira-app)
7. [Camada Nativa C++ e Recompilação (`src/`, `app/src/main/cpp/`, `generated/`)](#7-camada-nativa-c-e-recompilação-src-appsrcmaincpp-generated)
8. [Dependências Externas, Patches e Git (`external/`, `patches/`)](#8-dependências-externas-patches-e-git-external-patches)
9. [Ferramentas, Automação, Drivers e Laboratório (`tools/`, `build/lab/`)](#9-ferramentas-automação-drivers-e-laboratório-tools-buildlab)
10. [Histórico de APKs Gerados (`APK/`)](#10-histórico-de-apks-gerados-apk)
11. [Documentação Auxiliar (`docs/`, `PROGRESS.md`)](#11-documentação-auxiliar-docs-progressmd)
12. [Guia de Comandos (Build, Codegen e Benchmark)](#12-guia-de-comandos-build-codegen-e-benchmark)

---

## 1. Visão Geral e Especificações

| Propriedade | Valor |
|---|---|
| **Application ID / Namespace** | `com.dfdx047.darksouls` |
| **Versão atual** | `0.3.2-playable-ds1` (`versionCode = 5`) |
| **Arquitetura alvo** | `arm64-v8a` (`-march=armv8-a` padrão no Gradle; configurável via `-Pds.march`) |
| **Android SDK** | `minSdk = 30` (Android 11), `targetSdk = 35`, `compileSdk = 36` |
| **Android NDK / CMake** | NDK `28.2.13676358`, CMake `>= 3.25` (fallback `3.31.6`), STL `c++_shared` |
| **Toolchain JVM / Kotlin / UI** | Java 17, AGP `8.13.0`, Kotlin `2.2.10`, Jetpack Compose BOM `2025.09.00`, Material 3 |
| **Padrão C++** | C++23 (`CMAKE_CXX_STANDARD 23`) |
| **Runtime base** | ReXGlue SDK v0.10.0 (`iExplosiveRage/rexglue-sdk`, commit `465f9ef502`) + 198 patches Android |
| **Renderização / Janela / Áudio** | Vulkan (GPU plugin `xenos`), SDL3, AAudio, `libadrenotools` |
| **Idiomas da UI** | Português (`values`), Inglês (`values-en`) e Espanhol (`values-es`) |
| **Tamanho total da pasta** | ~18,5 GB (incluindo assets extraídos, builds, SDK e histórico de APKs) |

---

## 2. Estado Atual e Diagnóstico de Performance

> Fonte detalhada e diário de trabalho em [`PROGRESS.md`](PROGRESS.md).

### Estado por jogo

| Jogo | Codegen (`generated/`) | Build nativo (`app/build.gradle.kts`) | Estado |
|---|---|---|---|
| **Dark Souls (DS1)** | Concluído (`592` arquivos, `306 MB`) | **Ligado** (`DS_BUILD_DS1=ON`) | **Jogável** (boot → avisos → título → LOAD GAME → in-game no Northern Undead Asylum; áudio sem underruns; ~24 FPS no Mi A3). |
| **Dark Souls II (DS2)** | Concluído (`762` arquivos, `393 MB`) | **Desligado** (`ds.buildDs2` padrão `false`) | **Não iniciado** em runtime; assets existem no PC (`assets/ds2`, 5,5 GB), ainda pendentes de cópia para o aparelho de teste. |

### O que já está estável
- **Launcher "Fogueira"** em Jetpack Compose: tela dividida DS1/DS2 com artes originais, divisória de brasa, brasas animadas, fontes Cinzel e Cormorant Garamond, suporte a gamepad (D-Pad/L1/R1) e todas as abas de configuração dual-game.
- **Importação e armazenamento no aparelho**: pasta `files/games/ds1`, arquivos `ds1.toml`/`ds2.toml`, logs em `logs/`, suporte a leitura direta de ISO (XDVDFS) ou pasta extraída.
- **Pipeline de build incremental**: `./gradlew assembleDebug` leva ~15 s quando só o código do app muda.
- **Suíte de testes automatizados (debug)**: `AutoPilot`, captura de frametime por `VdSwap`, `tools/bench.sh`, `tools/ab.sh`, `tools/bench_stats.py` e traces Perfetto (`build/lab/`).

### Baseline e Gargalo Identificado (DS1 no Mi A3)
- **Dispositivo de referência**: Xiaomi Mi A3 (Snapdragon 665 / Adreno 610, driver Turnip PurpleVK 25.1, resolução interna `640x360` = 50%, overlay ligado).
- **Ponto P1**: fogueira do pátio do Northern Undead Asylum (parado, câmera padrão).

| Medição | FPS méd | Mín (1 s) | 1% low | p50 | p95 | p99 | >50 ms | GPU ms/frame | Draws/frame | Underruns |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| P1 60 s (`base_p1`) | 23,7 | 21,7 | 9,6 | 33,7 ms | 67,9 ms | 99,7 ms | 400/1432 | 25,6 (máx 48) | 2306 | 0 |
| P1 30 s (`vsync=false`) | 26,5 | 26,3 | 17,7 | 37,4 ms | 51,8 ms | 54,6 ms | 56/693 | 22,9 | 2015 | 0 |

- **Uso de CPU por thread (`top`)**: `GPU Commands` 40%, `HighGraphics` 32%, `Main XThread` 27%, `XThread worker` 14% (já rodando 93–98% do tempo nos núcleos grandes A73 — fixar afinidade não trouxe ganho).
- **Testes A/B já descartados (sem ganho)**: `vulkan_submit_on_primary_buffer_end=true` (23,5 FPS), `vulkan_mid_frame_submission_draws=1100` (24,0 FPS) e `600` (23,2 FPS), afinidade de CPU em `cpu4-7` (24,1–24,2 FPS).
- **Causa raiz medida via Perfetto (`build/lab/ds1_p1_novsync.pftrace`)**:
  1. A `SDLThread` segura o **mutex da única `VkQueue`** enquanto espera a GPU (`kgsl-events`, 35–50 ms) dentro do present (`vkQueuePresentKHR` / submit do paint).
  2. Com isso, a thread `GPU Commands` (command processor) dorme ~17 ms/frame esperando a `SDLThread`, e `HighGraphics` entra em polling de 1 ms (~17 ms/frame), serializando CPU e GPU.
  3. Em paralelo, o custo da GPU (~23 ms) permitiria cravar 30 FPS.
- **Ponto de parada atual**: commit WIP `1324074` (`WIP 0199`) na branch `autonomous-work` do `external/rexglue-sdk` com instrumentação `rex::perf::RecordQueueOp` (ainda não compilada nem ligada ao `Dbz3LogGuestPerformanceVulkan`).
- **Observação registrada**: `frame_rate = "30"` gravado pelo launcher no `ds1.toml` é atualmente ignorado pelo runtime (cvar inexistente no SDK).

---

## 3. Jogos-Alvo e Entradas Fixadas (`assets/`)

Definidos em [`tools/versions.env`](tools/versions.env) e [`docs/ROADMAP_PORT.md`](docs/ROADMAP_PORT.md):

| Jogo | Edição / Disco | Executável XEX | Tamanho XEX | Title ID | Media ID | SHA-1 | Pasta (`assets/`) |
|---|---|---|---:|---|---|---|---|
| **Dark Souls** | Dark Souls (USA) (En,Fr,Es) (Rev 1) — Redump | `assets/ds1/default.xex` | 18.530.304 B | `4E4D083A` | `23025213` | `50a6d16f479a75edc28fbd01c0324f7876d50c70` | `3,8 GB` (`dvdbnd0/1.bdt/.bhd5`, `moveu/`, `movna/`, `nxeart`) |
| **Dark Souls II** | Scholar of the First Sin (USA) (Disc 1) | `assets/ds2/Default.xex` | 22.167.552 B | `465307E4` | `458B3E06` | `a3e7f5f4970e13d5b5d25f947e393a04afe49449` | `5,5 GB` (`GameData1/2.bdt/.bhd`, `font/`, `movie/`, `param/`, `regulation*.bnd.dcx`, `sfx/`, `shader/`, `sound/`) |

---

## 4. Estrutura Completa de Pastas e Arquivos

```text
DarkSoulsAndroid/                       (~18,5 GB no total)
├── APK/                                [3,3 GB | ignorado no git] Builds organizados por finalidade
│   ├── debug/                          [1,6 GB] 14 APKs de depuração (v0.1.0 a v0.3.2)
│   ├── teste/                          [1,6 GB] 14 APKs para testes em dispositivos
│   └── versao-jogavel/                 [188 MB] 2 APKs estáveis jogáveis (v0.3.0 e v0.3.2)
├── app/                                [2,9 GB | app/build e app/.cxx ignorados] Módulo Android
│   ├── build.gradle.kts                Configuração Gradle, NDK/CMake, flavors de build e Compose
│   ├── proguard-rules.pro              Regras de minificação para release
│   └── src/
│       ├── debug/AndroidManifest.xml   Exporta GameActivity só no debug (para adb/bench.sh)
│       └── main/
│           ├── AndroidManifest.xml     Activities, permissões, processo :game e FileProvider
│           ├── assets/
│           │   └── gamecontrollerdb_android.txt  Base SDL de mapeamento de gamepads
│           ├── cpp/                    Camada C++ Android (CMakeLists, hooks VdSwap, JNI)
│           ├── java/                   36 arquivos Kotlin/Java (~8.039 linhas)
│           └── res/                    Fontes, artes DS1/DS2, ícones, strings (PT/EN/ES), XMLs
├── assets/                             [9,3 GB | ignorado no git] Arquivos extraídos dos discos X360
│   ├── ds1/                            [3,8 GB] Dark Souls 1 (default.xex + BDT/BHD5 + vídeos)
│   └── ds2/                            [5,5 GB] Dark Souls II SotFS (Default.xex + GameData + assets)
├── build/                              [193 MB | ignorado no git] Artefatos de build e laboratório
│   └── lab/                            Benchmarks (.txt/.log/.top/.png/.tsv), traces Perfetto,
│                                       scripts tp_q1..4.py, venv Python e backup do save DS1
├── docs/                               [932 KB] Documentação e protótipo visual do launcher
│   ├── ROADMAP_PORT.md                 Roadmap de port e entradas XEX fixadas
│   ├── preview_art_alignment.jpg       Referência visual de alinhamento das artes
│   └── launcher-proposal/              Protótipo interativo Fogueira.dc.html + assets + runtime
├── external/                           [2,0 GB | ignorado no git] Dependências nativas
│   ├── rexglue-sdk/                    Fork ReXGlue v0.10.0 com patches aplicados + submódulos
│   ├── adrenotools/                    libadrenotools para carregamento de drivers Vulkan custom
│   └── build-host/                     Build host Linux x86_64 do binário `rexglue` (codegen)
├── generated/                          [699 MB | ignorado no git] C++ gerado pelo ReXGlue codegen
│   ├── ds1/                            [306 MB] 592 arquivos (fontes recompiladas + ds1_pch.h + sources.cmake)
│   ├── ds2/                            [393 MB] 762 arquivos (fontes recompiladas + ds2_pch.h + sources.cmake)
│   └── rexglue.cmake                   Helper CMake gerado pelo SDK
├── gradle/wrapper/                     Gradle Wrapper (jar + properties)
├── patches/                            [6,5 MB] 198 patches do SDK (0000–0198) + subpasta renut/ (69)
├── src/                                [12 KB] Entrypoints C++ compartilhados dos jogos
│   ├── souls_app.h                     Classe base SoulsApp (herda rex::ReXApp)
│   ├── ds1_main.cpp                    Entrypoint Ds1App (`REX_DEFINE_APP(ds1, ...)`)
│   └── ds2_main.cpp                    Entrypoint Ds2App (`REX_DEFINE_APP(ds2, ...)`)
├── tools/                              [38 MB] Scripts de setup, codegen, empacotamento, bench e drivers
│   ├── versions.env                    Versões, commits e SHA-1 fixados
│   ├── setup-sdk.sh                    Clona/prepara rexglue-sdk, submódulos e aplica patches
│   ├── apply-sdk-patches.sh            Aplica patches/sdk e patches/sdl3 de forma idempotente
│   ├── verify-sdk-patches.sh           Confere que a série recompõe o SDK local, arquivo a arquivo
│   ├── codegen.sh                      Executa `rexglue codegen` validando SHA-1 dos XEX
│   ├── pack-libgame.py                 Empacota/encripta libgame.so em `.zdat` (ZDT2 AES-256-GCM)
│   ├── bench.sh                        Benchmark automatizado ponta a ponta via adb + AutoPilot
│   ├── ab.sh                           Testes A/B ao vivo de cvars e afinidade de threads
│   ├── bench_stats.py                  Consolida métricas de frametime, GPU, CPU e áudio em TSV
│   ├── zarchive                        Binário auxiliar ZArchive
│   └── drivers/                        Pacotes Turnip locais (T19, T30 e Turnip v27.0.0-R2)
├── build.gradle.kts                    Plugins raiz (AGP 8.13.0, Kotlin 2.2.10, Compose)
├── settings.gradle.kts                 Configuração de repositórios e inclusão de `:app`
├── gradle.properties                   JVM `-Xmx4g`, build paralelo, AndroidX
├── local.properties                    [ignorado no git] Caminhos locais do Android SDK/CMake
├── ds1_manifest.toml                   Manifesto ReXGlue do Dark Souls 1
├── ds1_overrides.toml                  24 endereços de funções indiretas coletadas para DS1
├── ds2_manifest.toml                   Manifesto ReXGlue do Dark Souls II
├── ds2_overrides.toml                  Arquivo de overrides para DS2 (pronto para coleta)
├── souls_codegen.toml                  Flags globais de otimização do gerador de código ReXGlue
├── fptr_scan.txt                       [132 KB] Resultado de varredura de ponteiros de função
├── PROGRESS.md                         Relatório e memória técnica do trabalho de otimização
├── gradlew / gradlew.bat               Scripts executáveis do Gradle Wrapper
└── .gitignore                          Exclui caches, builds, assets, external, generated e APKs
```

---

## 5. Arquitetura do Sistema

```mermaid
flowchart TD
    XEX["Xbox 360 XEX<br/>(assets/ds1/default.xex / ds2/Default.xex)"] -->|"tools/codegen.sh + *.toml"| GEN["C++ Recompilado<br/>(generated/ds1 e generated/ds2)"]
    GEN -->|"app/src/main/cpp/CMakeLists.txt"| SO["libgame_ds1.so / libgame_ds2.so"]
    SDK["external/rexglue-sdk<br/>(+ 198 patches Android + SDL3)"] --> SO
    AT["external/adrenotools"] -->|"Driver Vulkan custom<br/>(Turnip / RADV / PanVK)"| SO
    SRC["src/souls_app.h + ds1_main.cpp<br/>+ android_hooks.cpp + game_state_jni.cpp"] --> SO

    subgraph APK["APK Android (com.dfdx047.darksouls)"]
        LA["LauncherActivity<br/>(Processo principal — Compose 'Fogueira')"]
        GA["GameActivity : SDLActivity<br/>(Processo isolado ':game')"]
        OV["GameOverlay + TouchControlsView<br/>+ SoulsPad + AutoPilot (debug)"]
        LA -->|"Intent (SoulsGame.EXTRA)<br/>+ ds1.toml / ds2.toml"| GA
        GA --> OV
        GA -->|"JNI / SDL_main"| SO
    end
```

### Separação de processos e ciclo de execução
1. **`LauncherActivity`** (processo principal): apresenta a tela dividida "Fogueira" (DS1 à esquerda, DS2 à direita), gerencia importação de discos/pastas, configurações por jogo (`ds1.toml` / `ds2.toml`), drivers Vulkan, backups de saves e editor de controles.
2. **`GameActivity`** (processo dedicado `:game`, `singleInstance`, `sensorLandscape`): herda `SDLActivity`, configura variáveis de ambiente (`REX_APP_DIR`, `REX_NATIVE_LIB_DIR`, `REX_ASYNC_SHADER_COMPILATION`, `DBZ3_COLLECT_UNREGISTERED=1`, `SOULS_ISO_FD` se ISO direta), instala o driver Vulkan selecionado via `adrenotools`, aplica `cvars.txt`, carrega `libSDL3.so`, `librexruntime.so`, `librexgpu-xenos.so` e `libgame_<id>.so`, e inicia o runtime com `--config=<appDir>/<game>.toml`.
3. **Overlay e Entrada**: `GameOverlay` anexa controles virtuais (`TouchControlsView`), menu in-game (pausa real no `VdSwap` + pausa de áudio via `NativeGameState`) e, em builds `debug`, registra `AutoPilot` para automação via `adb`.

---

## 6. Aplicativo Android e Launcher "Fogueira" (`app/`)

O módulo `app` contém **36 arquivos Kotlin/Java** (~8.039 linhas) sob `app/src/main/java/`:

### Núcleo do App
- [`DarkSoulsApp.kt`](app/src/main/java/com/dfdx047/darksouls/DarkSoulsApp.kt) (21 linhas): inicialização global (`Application`), caminhos e logging.
- [`LauncherActivity.kt`](app/src/main/java/com/dfdx047/darksouls/LauncherActivity.kt) (57 linhas): host Jetpack Compose do launcher.

### Interface do Usuário (`ui/`)
- [`LauncherApp.kt`](app/src/main/java/com/dfdx047/darksouls/ui/LauncherApp.kt) (342 linhas): navegação entre `BonfireScreen` e as abas de configuração (`GAMES`, `GRAPHICS`, `CONTROLS`, `DRIVERS`, `MORE`, `SYSTEM`, `DEBUG`, `ABOUT`), com `NavigationBar`/`NavigationRail` responsivo e validação de instalação/build nativo.
- [`LauncherViewModel.kt`](app/src/main/java/com/dfdx047/darksouls/ui/LauncherViewModel.kt) (465 linhas): estado unificado do jogo selecionado (`DS1`/`DS2`), detecção de instalações, importação assíncrona, configurações, drivers e ações de sistema.
- [`BonfireScreen.kt`](app/src/main/java/com/dfdx047/darksouls/ui/screens/BonfireScreen.kt) (651 linhas): tela inicial "Fogueira" fiel ao protótipo `Fogueira.dc.html` (split DS1/DS2 com zoom/saturação, divisória de brasa, halo pulsante, espada espiral inclinada em `-6°`, brasas animadas e navegação por controle).
- [`GamesScreen.kt`](app/src/main/java/com/dfdx047/darksouls/ui/screens/GamesScreen.kt) (170 linhas): gerenciamento de arquivos do DS1 e DS2 (importação por pasta ou ISO XDVDFS).
- [`PerformanceScreen.kt`](app/src/main/java/com/dfdx047/darksouls/ui/screens/PerformanceScreen.kt) (285 linhas): presets gráficos (`MINIMUM`, `LIGHT`, `BALANCED`, `HIGH`, `ULTRA`), resolução interna (`360p`, `540p`, `720p`, `1080p`, `1440p`, `4K`), taxa de quadros (`30`, `60`, `120 interpolado`), pós-processamento (`bilinear`, `cas`, `fsr`), `FXAA`, filtro anisotrópico, proporção de tela e indicador de FPS.
- [`ControlsScreen.kt`](app/src/main/java/com/dfdx047/darksouls/ui/screens/ControlsScreen.kt) (238 linhas): configuração de controles virtuais, deadzone, vibração e atalhos para o editor de layout e mapeador de gamepad.
- [`DriversScreen.kt`](app/src/main/java/com/dfdx047/darksouls/ui/screens/DriversScreen.kt) (265 linhas): detecção de GPU/SoC, download direto de releases no GitHub, importação manual de `.zip`/`.adpkg` e seleção de driver Vulkan ativo.
- [`MoreAndSystemScreens.kt`](app/src/main/java/com/dfdx047/darksouls/ui/screens/MoreAndSystemScreens.kt) (394 linhas): telas `More`, `System` (tema Fogueira/Material You, idioma PT/EN/ES, orientação, backup/restauração de saves, exportação de logs), `Debug` (logs GPU, perf logging, toggles de otimização Xenos) e `About`.
- [`Common.kt`](app/src/main/java/com/dfdx047/darksouls/ui/components/Common.kt) (337 linhas) e [`Theme.kt`](app/src/main/java/com/dfdx047/darksouls/ui/theme/Theme.kt) (189 linhas): componentes reutilizáveis e paleta/tipografia (Cinzel + Cormorant Garamond).

### Camada de Dados (`data/`)
- [`SoulsGame.kt`](app/src/main/java/com/dfdx047/darksouls/data/SoulsGame.kt) (51 linhas): enum `DS1` / `DS2` com IDs, diretórios, `.toml`, `Title ID` e nome de biblioteca (`libgame_ds1` / `libgame_ds2`).
- [`GameConfig.kt`](app/src/main/java/com/dfdx047/darksouls/data/GameConfig.kt) (310 linhas): modelo de configuração, presets gráficos, serialização/leitura de `ds1.toml` e `ds2.toml` para `rex::cvar::LoadConfig`.
- [`GameFiles.kt`](app/src/main/java/com/dfdx047/darksouls/data/GameFiles.kt) (218 linhas): validação, cópia e inspeção de instalações de DS1 e DS2.
- [`IsoSource.kt`](app/src/main/java/com/dfdx047/darksouls/data/IsoSource.kt) (74 linhas) e [`Xdvdfs.kt`](app/src/main/java/com/dfdx047/darksouls/data/Xdvdfs.kt) (86 linhas): suporte a leitura/validação de imagens ISO de Xbox 360 (XDVDFS) e abertura de file descriptor (`SOULS_ISO_FD`) sem extração obrigatória.
- [`SaveManager.kt`](app/src/main/java/com/dfdx047/darksouls/data/SaveManager.kt) (99 linhas): backup e restauração de saves por jogo.
- [`LauncherPrefs.kt`](app/src/main/java/com/dfdx047/darksouls/data/LauncherPrefs.kt) (108 linhas), [`AppPaths.kt`](app/src/main/java/com/dfdx047/darksouls/data/AppPaths.kt) (57 linhas), [`TomlLite.kt`](app/src/main/java/com/dfdx047/darksouls/data/TomlLite.kt) (90 linhas), [`AppLog.kt`](app/src/main/java/com/dfdx047/darksouls/data/AppLog.kt) (52 linhas), [`LogExporter.kt`](app/src/main/java/com/dfdx047/darksouls/data/LogExporter.kt) (74 linhas) e [`Http.kt`](app/src/main/java/com/dfdx047/darksouls/data/Http.kt) (75 linhas).

### Controles e Gamepad (`controls/` & `org/libsdl/app/`)
- [`ControlModel.kt`](app/src/main/java/com/dfdx047/darksouls/controls/ControlModel.kt) (239 linhas): modelo e layout padrão Dark Souls dos botões/analógicos virtuais na tela.
- [`ControlsEditorActivity.kt`](app/src/main/java/com/dfdx047/darksouls/controls/ControlsEditorActivity.kt) (236 linhas): editor visual de posição, escala e opacidade dos botões virtuais.
- [`PadMapper.kt`](app/src/main/java/com/dfdx047/darksouls/controls/PadMapper.kt) (114 linhas) e [`PadMapperActivity.kt`](app/src/main/java/com/dfdx047/darksouls/controls/PadMapperActivity.kt) (150 linhas): remapeamento interativo de controles físicos.
- [`SoulsPad.java`](app/src/main/java/org/libsdl/app/SoulsPad.java) (101 linhas): ponte Java → SDL3 para injeção de botões e eixos de controle virtual.

### Drivers Vulkan (`drivers/`)
- [`DriverRepository.kt`](app/src/main/java/com/dfdx047/darksouls/drivers/DriverRepository.kt) (289 linhas): detecção automática de GPU (`Adreno`, `Xclipse`, `Mali` / `Mali Valhall`) e catálogo integrado de repositórios GitHub:
  - **Adreno (Turnip)**: `MrPurple666/purple-turnip`, `StevenMXZ/freedreno_turnip-CI`, `K11MCH1/AdrenoToolsDrivers`, `bmdhacks/armsx2-turnip`.
  - **Exynos Xclipse (RADV, API >= 34)**: `JimVulkan/radv-xclipse`, `Matheus-TestUser1/radv-xclipse`.
  - **Mali (PanVK)**: `JimVulkan/mali-panvk`, `zenithblue-oss/panvk-kbase-android`.
- [`TurnipSupport.java`](app/src/main/java/com/dfdx047/darksouls/drivers/TurnipSupport.java) (148 linhas): regras de compatibilidade e variáveis de ambiente automáticas para Turnip.

### Runtime de Jogo (`game/`)
- [`GameActivity.java`](app/src/main/java/com/dfdx047/darksouls/game/GameActivity.java) (458 linhas): bootstrap do processo `:game`, modo imersivo, `setSustainedPerformanceMode(true)`, carregamento de driver Vulkan, diálogo de teclado nativo para `XamShowKeyboardUI` (patch `0195`), e integração com `GameOverlay` e `AutoPilot`.
- [`GameOverlay.kt`](app/src/main/java/com/dfdx047/darksouls/game/GameOverlay.kt) (414 linhas): menu in-game (pausar/retomar, volume, controles, encerrar).
- [`TouchControlsView.kt`](app/src/main/java/com/dfdx047/darksouls/game/TouchControlsView.kt) (1.014 linhas): renderização e processamento multitoque de analógicos, gatilhos, D-Pad e botões de face.
- [`NativeGameState.kt`](app/src/main/java/com/dfdx047/darksouls/game/NativeGameState.kt) (55 linhas): declarações JNI ligadas a `game_state_jni.cpp`.
- [`AutoPilot.kt`](app/src/main/java/com/dfdx047/darksouls/game/AutoPilot.kt) (113 linhas): receptor de broadcast `com.dfdx047.darksouls.CMD` (ativo somente em `BuildConfig.DEBUG`) suportando `press`, `axis`, `cvar`, `pin`, `bench-start` e `bench-stop`.

### Recursos (`app/src/main/res/` e `assets/`)
- Fontes: `cinzel_regular.ttf`, `cormorant_garamond_regular.ttf`, `cormorant_garamond_italic.ttf`.
- Artes: `drawable-nodpi/art_ds1.jpg` e `art_ds2.jpg`.
- Strings localizadas: `values/strings.xml` (PT), `values-en/strings.xml` (EN), `values-es/strings.xml` (ES) e `xml/locales_config.xml`.
- Asset SDL: `app/src/main/assets/gamecontrollerdb_android.txt`.

---

## 7. Camada Nativa C++ e Recompilação (`src/`, `app/src/main/cpp/`, `generated/`)

### Entrypoints (`src/`)
- [`src/souls_app.h`](src/souls_app.h): classe `SoulsApp : public rex::ReXApp` compartilhada entre DS1 e DS2. Configura:
  - `game_data_root` → `<app_dir>/games/<ds1|ds2>` (ou `/proc/self/fd/<SOULS_ISO_FD>` quando montando ISO direta).
  - `user_data_root` → `<app_dir>/user_data/<ds1|ds2>` e `cache_root` → `user_data/cache`.
  - `gpu_plugin = "xenos"` e `gpu_allow_invalid_fetch_constants = true`.
- [`src/ds1_main.cpp`](src/ds1_main.cpp): instancia `Ds1App` apontando para `generated/ds1/ds1_init.h` e `default.xex`.
- [`src/ds2_main.cpp`](src/ds2_main.cpp): instancia `Ds2App` apontando para `generated/ds2/ds2_init.h` e `Default.xex`.

### Build CMake e Hooks Android (`app/src/main/cpp/`)
- [`CMakeLists.txt`](app/src/main/cpp/CMakeLists.txt):
  - Adiciona `external/rexglue-sdk` (Vulkan ON, Tracy/Tests/DLSS/FSR SDK/FidelityFX OFF) e `external/adrenotools` (`REX_HAS_ADRENOTOOLS=1`).
  - Função `ds_add_game(...)`: compila `GENERATED_SOURCES` como `OBJECT` library com Precompiled Header (`ds1_pch.h` / `ds2_pch.h`), `-ffp-contract=off`, `-fno-strict-aliasing`, `-fomit-frame-pointer` e `-gline-tables-only`; linka em biblioteca compartilhada (`libgame_ds1.so` / `libgame_ds2.so`) com `-Wl,-Bsymbolic-functions`, `rex::runtime`, `rex::gpu-xenos`, `imgui::imgui`, `android` e `log`.
- [`android_hooks.cpp`](app/src/main/cpp/android_hooks.cpp):
  - Registra `SoulsPausePoint` no ponteiro global `rex_vdswap_hook` (chamado a cada `VdSwap`).
  - Conta frames, registra timestamps em nanosegundos quando o benchmark está ativo (`g_souls_bench`), e suspende a thread do jogo quando pausado via `condition_variable`.
  - Implementa `SoulsPinThreads(mask, prefixes)` lendo `/proc/self/task/<tid>/comm` e aplicando `sched_setaffinity`.
- [`game_state_jni.cpp`](app/src/main/cpp/game_state_jni.cpp): expõe os métodos JNI de `NativeGameState`:
  - `nativeSetPaused` (pausa `VdSwap` + `AudioSystem::Pause/Resume`), `nativeFrames`, `nativeSetCvar`, `nativeSetVolume` (curva quadrática em `rex::audio::SetOutputGain`), `nativeBenchStart`, `nativeBenchStop` (grava intervalos em ms), `nativePinThreads` e `nativeInvokeCommand`.

### Manifestos, Overrides e Código Gerado
- [`souls_codegen.toml`](souls_codegen.toml): flags de geração de código do ReXGlue (`cr_as_local`, `ctr_as_local`, `xer_as_local`, `non_volatile_as_local`, `elide_lr_stores`, `fp_moves_modeless`, `fp_compares_modeless`, `fp_mode_lookahead`, `fcti_inline`, `fctiwz_inline`, `fp_copy_pairs`, `div_inline`, `dform_disp_split`, `skip_msr`).
- [`ds1_manifest.toml`](ds1_manifest.toml) + [`ds1_overrides.toml`](ds1_overrides.toml): 24 funções indiretas coletadas (`0x82225AE0`..`0x82BB6EB0`).
- [`ds2_manifest.toml`](ds2_manifest.toml) + [`ds2_overrides.toml`](ds2_overrides.toml): pronto para coleta de indiretas do DS2.
- `fptr_scan.txt` (132 KB): saída de varredura de ponteiros de função.
- `generated/ds1/` (592 arquivos, 306 MB) e `generated/ds2/` (762 arquivos, 393 MB).

---

## 8. Dependências Externas, Patches e Git (`external/`, `patches/`)

### Repositórios e Checkpoints Git

| Repositório | Tag de checkpoint | Branch ativa | Observação |
|---|---|---|---|
| Raiz (`DarkSoulsAndroid`) | `checkpoint-before-autonomous` (`40aaa52`) | `autonomous-work` (`448a877`) | `git init` local com tooling de benchmark e `PROGRESS.md` |
| `external/rexglue-sdk` | `checkpoint-before-autonomous` (`b769fa4`) | `autonomous-work` (`1324074`) | Base `465f9ef502` + patches aplicados + commit WIP `0199` |
| `external/rexglue-sdk/thirdparty/sdl3` | `checkpoint-before-autonomous` (`2e465e767`) | `autonomous-work` | Base `release-3.4.14` + ajustes AAudio Android |

Outras pastas em `external/`:
- `external/adrenotools/`: clone local de `bylaws/libadrenotools` (com hooks `main_hook`, `file_redirect_hook`, `gsl_alloc_hook`, `hook_impl`).
- `external/build-host/`: build CMake/Ninja para host Linux x86_64 que produz o compilador `rexglue` usado pelo `codegen.sh`.

### Série de Patches (`patches/`)
Total de **198 patches principais** (`0000`–`0198`) + **69 patches** em `patches/renut/`:
- **`0000`–`0098`**: base Android de `Dragon Fury` / `Dragon Burst` (core Android, `libcxx`, Bionic mutex, áudio estéreo, MMIO fast path, pipeline cache Vulkan, otimizações de render target/resolve/MSAA, suporte Mali/Adreno, fullscreen, sockets POSIX, fontes overlay, diagnósticos de GPU/kernel).
- **`0100`–`0193`**: evolução da série Android (`ProjectSwordMan` / MGR): estatísticas e watchdog de áudio (`0180`–`0182`), XMA (`0183`), overlay de FPS (`0185`), rumble/AAudio xruns (`0186`), pipelines assíncronas Vulkan (`0187`), sincronização de semáforos/waits (`0188`–`0189`), PPC global lock (`0190`), STFS/XAM (`0191`–`0192`), SGSR present effect (`0193`).
- **Específicos de Dark Souls (`0194`–`0198`)**:
  - `0194-souls-xsocket-getsockopt-posix.patch`: implementa `XSocket::GetOption` POSIX (`TCP_NODELAY`, etc.).
  - `0195-souls-android-keyboard-ui.patch`: integra `XamShowKeyboardUI` com diálogo de teclado nativo Android via JNI.
  - `0196-codegen-gapfill-bctr-and-data-scan.patch`: melhora `phase_gapfill` no codegen dividindo regiões em `bctr` não-switch (thunks MSVC) e varredura de dados.
  - `0197-souls-tight-render-area-and-pass-profiler.patch`: área de renderização justa (`tight render area`) e profiler de passes GPU no `DeferredCommandBuffer`.
  - `0198-souls-adreno-30fps-optimizations.patch`: otimizações de render target cache (`dbz3_rt_direct`, elisão de restores de tela inteira) voltadas a Adreno.
- **`patches/renut/` (`0001`–`0069`)**: biblioteca de patches de referência do renderer/plume/ZeroFG/FSR1/SGSR1/Mali herdada da base de ports.

> Desde a 0.6.3, só `patches/sdk/` e `patches/sdl3/` são aplicados. `0000-bonfire-v0.6.2.patch` é a diferença completa entre o commit fixado e o SDK da v0.6.2; cada correção posterior é um patch novo. A série numerada na raiz de `patches/` ficou como histórico e crédito de origem: ela não recompõe a árvore.

---

## 9. Ferramentas, Automação, Drivers e Laboratório (`tools/`, `build/lab/`)

### Scripts em `tools/`
- [`tools/versions.env`](tools/versions.env): fixa `SDK_REPO`, `SDK_COMMIT`, `APP_ID`, caminhos e SHA-1 dos XEX de DS1 e DS2.
- [`tools/setup-sdk.sh`](tools/setup-sdk.sh): clona o `rexglue-sdk` no commit fixado, inicializa os 19 submódulos necessários (excluindo `moltenvk`, `tracy`, `catch2`) e chama `apply-sdk-patches.sh`.
- [`tools/apply-sdk-patches.sh`](tools/apply-sdk-patches.sh): aplica `patches/sdk/` e `patches/sdl3/` em ordem, registrando o estado em `.bonfire-patches` dentro de cada árvore.
- [`tools/verify-sdk-patches.sh`](tools/verify-sdk-patches.sh): refaz o SDK num clone limpo e falha se algum arquivo divergir da árvore local.
- [`tools/codegen.sh`](tools/codegen.sh): valida o SHA-1 do XEX e executa `rexglue codegen <manifest> --scan_data_function_pointers --force` para `ds1`, `ds2` ou `all`.
- [`tools/pack-libgame.py`](tools/pack-libgame.py): utilitário para empacotar `libgame.so` comprimido (zlib nível 9) e encriptado em blocos de 1 MiB (`ZDT2`, AES-256-GCM derivado do SHA-256 da imagem PE do `default.xex`).
- [`tools/bench.sh`](tools/bench.sh): benchmark reprodutível no aparelho via `adb` — restaura o save de teste (`build/lab/save-ds1-2026-12-01/`), injeta `cvars.txt`, abre `GameActivity`, navega automaticamente pelos menus usando classificação de tela com `PIL`, executa cenário (`p1`, `p2` ou `p3`), coleta frametimes, `top -H`, screenshot e logs, e grava resumo em `build/lab/bench/resumo.tsv`.
- [`tools/ab.sh`](tools/ab.sh): executa rodadas A/B ao vivo alterando `cvar`s ou comandos `!pin` via `AutoPilot` com o jogo aberto (`KEEP=1`), registrando em `build/lab/bench/ab.tsv`.
- [`tools/bench_stats.py`](tools/bench_stats.py): calcula FPS médio, mínimo (janela de 1 s), 1% low, p50/p95/p99, spikes `>40ms`/`>50ms`, média/máximo de GPU ms, draw calls, underruns de áudio e top threads de CPU.
- `tools/zarchive`: binário auxiliar para arquivos `.zar`.

### Drivers Vulkan Locais (`tools/drivers/`)
- `turnip_mrpurple_T19.zip` (2,4 MB) + `t19_unpacked/` (`meta.json`, `vulkan.purple.so`)
- `turnip_mrpurple_T30.zip` (3,6 MB) + `t30_unpacked/` (`meta.json`, `vulkan.purple.so`)
- `Turnip_v27.0.0-R2.zip` (2,6 MB)

### Laboratório de Profiling (`build/lab/`)
- `bench/`: logs, frametimes, `top`, capturas `.png`, `resumo.tsv` e `ab.tsv` das medições de baseline e A/B.
- `trace.cfg`, `ds1_p1.pftrace`, `ds1_p1_gpu.pftrace`, `ds1_p1_novsync.pftrace`: traces Perfetto (sched + wakeups + GPU).
- `tp_q1.py` .. `tp_q4.py` + `venv/`: ambiente Python com `perfetto` e `pandas` para consultas nos traces.
- `save-ds1-2026-12-01/B13EBABEBABEBABE/`: backup íntegro do save de teste do DS1 (Warrior nível 4, Northern Undead Asylum).
- `baseline-logs/` e `build-*.log`: registros de execução e tempo de compilação.

---

## 10. Histórico de APKs Gerados (`APK/`)

Os APKs seguem a organização por finalidade em `APK/`:

| Subpasta | Conteúdo | Tamanho |
|---|---|---:|
| `APK/debug/` | 14 builds de depuração (`v0.1.0-alpha-launcher` até `v0.3.2-playable-ds1`) | 1,6 GB |
| `APK/teste/` | 14 builds para validação em dispositivos (`v0.1.0` até `v0.3.2`) | 1,6 GB |
| `APK/versao-jogavel/` | Builds estáveis jogáveis: `v0.3.0-playable-ds1.apk` (93 MB) e `v0.3.2-playable-ds1.apk` (95 MB) | 188 MB |

Evolução das versões empacotadas:
- `v0.1.0-alpha-launcher` (~60 MB): primeiro build focado no launcher Fogueira.
- `v0.1.1-dev-ds1` → `v0.1.7-dev-ds1` (~122 MB): integração nativa inicial do DS1.
- `v0.2.0-dev-ds1` → `v0.2.2-tightarea` (~119 MB): evolução de overrides, estabilidade e `tight render area`.
- `v0.3.0-playable-ds1` (93 MB) → `v0.3.2-playable-ds1` (95 MB): primeiras versões jogáveis do Dark Souls 1 em Android.

---

## 11. Documentação Auxiliar (`docs/`, `PROGRESS.md`)

- [`PROGRESS.md`](PROGRESS.md): memória viva de benchmarks, checkpoints Git, diagnóstico de gargalo Vulkan e lista de próximos passos.
- [`docs/ROADMAP_PORT.md`](docs/ROADMAP_PORT.md): especificação dos XEX fixados, base reaproveitada e etapas do port nativo.
- [`docs/launcher-proposal/`](docs/launcher-proposal/): protótipo web original do launcher (`Fogueira.dc.html`, `canvas.json`, `_runtime/` com React, `assets/` com as artes originais e [`README.md`](docs/launcher-proposal/README.md)).
- [`docs/preview_art_alignment.jpg`](docs/preview_art_alignment.jpg): referência de enquadramento das artes DS1/DS2.
- [Biblioteca de Patches Xbox 360 (`../Xbox360-Patches/`)](../Xbox360-Patches/README.md): índice unificado e deduplicado de 466 patches ReXGlue/Android organizados por categoria, sintoma e aparelho/GPU.

---

## 12. Guia de Comandos (Build, Codegen e Benchmark)

### Preparação do SDK e Codegen
```bash
# 1. Clonar/verificar rexglue-sdk, submódulos e aplicar patches
bash tools/setup-sdk.sh

# 2. Gerar código C++ recompilado (ds1, ds2 ou all)
bash tools/codegen.sh ds1
bash tools/codegen.sh ds2
```

### Build do APK (Gradle)
```bash
# Build padrão de debug (compila DS1 se generated/ds1 existir)
./gradlew assembleDebug

# Build release
./gradlew assembleRelease

# Somente UI do launcher (sem compilar C++ nativo)
./gradlew assembleDebug -Pds.uiOnly=true

# Ativar compilação do Dark Souls II junto com DS1
./gradlew assembleDebug -Pds.buildDs2=true

# Alterar microarquitetura ARM64 alvo (ex.: armv8.2-a)
./gradlew assembleDebug -Pds.march=armv8.2-a
```

### Benchmarks e AutoPilot (somente build `debug`)
```bash
# Benchmark completo no aparelho (cenários: p1, p2, p3)
bash tools/bench.sh <serial-adb> base_p1 p1

# Benchmark mantendo o jogo aberto para testes A/B em seguida
KEEP=1 SECS=30 bash tools/bench.sh <serial-adb> warm p1

# Rodada A/B ao vivo de cvars / afinidade de threads
bash tools/ab.sh <serial-adb> teste1 "base:" "novsync:vsync=false" "big:!pin f0 GPU Commands,HighGraphics"

# Comandos manuais via AutoPilot
adb shell am broadcast -a com.dfdx047.darksouls.CMD -p com.dfdx047.darksouls --es cmd "press A 150"
adb shell am broadcast -a com.dfdx047.darksouls.CMD -p com.dfdx047.darksouls --es cmd "cvar dbz3_perf_logging=true"

# Reinstalar APK v0.3.2 original (sem modificações experimentais)
adb install -r APK/debug/DarkSoulsAndroid-v0.3.2-playable-ds1-debug.apk
```
