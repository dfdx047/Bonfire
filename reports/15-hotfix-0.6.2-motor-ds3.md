# Relatório 15 — Hotfix `v0.6.2` (`versionCode 16`): Blindagem de Release & Motor DS3, Conquistas DS3, Notificação de Atualização, ADPF em Todos os Jogos e Triagem Discord/GitHub

- **Data:** 17/12/2026
- **Versão:** `v0.6.2` (`versionCode = 16`)
- **APK Final:** `APK/versao-jogavel/Bonfire-v0.6.2.apk` (175 MB / 183.738.301 bytes — inclui `libbbaot.so` + `libpkgtool.so` embutidos)
- **SHA-256 do APK:** `f2c33600a6e66be36ae63a0330f7c1bca07bd6b57305b2f4dfbe79428e1b1f7e`
- **Certificado de Assinatura (SHA-256):** `1a7325cfc351e27b9edf2882ace9ae2f1891989834de506e545c1f1a3fa9f532` (compatível com `adb install -r` sobre `v0.4.5`, `v0.6.0` e `v0.6.1`)
- **Paridade de Strings (PT-BR / EN / ES):** `493 / 493 / 493` (0 divergências)
- **Testes Unitários (`:stationz-cloud:test` + `:app:testDebugUnitTest`):** 100% verdes (`AppUpdaterTest`, `Ds3TrophiesTest`, `AdpfControllerTest`, `Ds3PkgExtractorTest`, suíte completa)

---

## 1. Causa Raiz do Risco de Empacotamento do Motor DS3 e Blindagem de Release (`Passo 0` e `Passo 1`)

### Diagnóstico factual da `v0.6.1`
Ao inspecionar tanto o APK local (`APK/versao-jogavel/Bonfire-v0.6.1.apk`) quanto o asset publicado na Release `v0.6.1` do GitHub (ambos com SHA-256 idêntico `8b7c3cd75f4579381e2dff247f8ebbf52c71286d67a3b69da7e1d3f408e0c7f3`, 128.437.135 bytes), confirmou-se que os 7 binários do runtime DS3 + assets já estavam empacotados nesse arquivo. **Entretanto**, a auditoria de `app/build.gradle.kts` e `tools/ds3/package_runtime.sh` revelou riscos estruturais reais que permitiam gerar um APK Release silenciosamente incompleto:

1. Em `app/build.gradle.kts`, `buildDs2` e `buildDs1Pc` tinham default `false` e `buildDs3` tinha default silencioso `auto` — rodar `./gradlew :app:assembleRelease` sem todas as flags `-Pds.build*=true` podia produzir um APK Release faltando motores sem qualquer erro.
2. `tools/ds3/package_runtime.sh` tratava `libVkLayer_bonfire_mali.so` como opcional (se ausente, apenas imprimia aviso e concluía com exit code `0`).
3. As tasks `merge*JniLibFolders` não dependiam diretamente de `packageDs3Runtime` e `stripDs1PcLibs` (apenas `preBuild`), permitindo corrida de empacotamento em builds parciais/incrementais.
4. Não existia verificação automatizada pós-build sobre o conteúdo final do APK Release (`lib/arm64-v8a/*.so` e `assets/ds3/*`).

### Correções permanentes aplicadas (`f029c17`)
- **`.gitignore`:** adicionado `discord/` para nunca commitar logs ou mensagens de usuários.
- **`AGENTS.md` e `CLAUDE.md`:** registrada a **REGRA CRÍTICA INEGOCIÁVEL** proibindo compilar, promover ou publicar qualquer Release sem todos os motores empacotados e auditados via `unzip -l`.
- **`app/build.gradle.kts` e `tools/ds3/package_runtime.sh`:**
  - Qualquer task Release (`assembleRelease`, `bundleRelease`, `packageRelease`) agora **força automaticamente** `buildDs1 = true`, `buildDs2 = true`, `buildDs1Pc = true`, `buildDs3 = true`, `dxvkVariant = "auto"` e `BONFIRE_REQUIRE_MALI_LAYER=1`, rejeitando `-Pds.uiOnly=true` ou `-Pds.buildDs3=false` em Release.
  - `merge*JniLibFolders` agora depende diretamente de `packageDs3Runtime` e `stripDs1PcLibs`.
  - Adicionada task automatizada **`verifyReleaseEngines`** acoplada via `finalizedBy` ao `assembleRelease`, que inspeciona o APK final e falha o build caso qualquer uma das **19 bibliotecas obrigatórias** de `lib/arm64-v8a/` (incluindo **`libbbaot.so`** ARMv8.0-A universal e **`libpkgtool.so`**) ou dos **5 assets obrigatórios** de `assets/ds3/` (incluindo **`assets/ds3/libbbaot.json`**) esteja ausente.
- **`Ds3Runtime.kt` e `Ds3PkgExtractor.kt`:**
  - `libbbaot.so` (130.337.656 bytes, `aot-v80` ARMv8.0-A universal, `catalog_hash 359c5ddab7be88da`, `image_hash 2d68d980db99570d`) embutido em `lib/arm64-v8a/libbbaot.so` com `keepDebugSymbols` preservando tamanho/SHA-256 exatos — carregado automaticamente sem exigir import manual (override manual opcional preservado).
  - Extrator nativo de `.PKG` PS4 (`ps4-pkg-tool`, shadPS4 PKG/PFS GPL-2.0, compilado com NDK r28 em `lib/arm64-v8a/libpkgtool.so`, 1,1 MB, zero dependências extras além de `libc/libm/libdl`) integrado à tela **Jogos → Dark Souls III** (**Instalar de .PKG**, progresso em bytes, cancelamento, suporte a jogo base `gd`, update `gp` e DLC `ac`, seguido automaticamente de `bb-prepare` + extração de ícones de troféus).

### Auditoria obrigatória `unzip -l APK/versao-jogavel/Bonfire-v0.6.2.apk`
```text
  1806416  1981-01-01 01:01   lib/arm64-v8a/libSDL3.so
   608048  1981-01-01 01:01   lib/arm64-v8a/libVkLayer_bonfire_mali.so
    10096  1981-01-01 01:01   lib/arm64-v8a/libandroidx.graphics.path.so
130337656  1981-01-01 01:01   lib/arm64-v8a/libbbaot.so
   108832  1981-01-01 01:01   lib/arm64-v8a/libbbcpu.so
 31500448  1981-01-01 01:01   lib/arm64-v8a/libbbgpu.so
   348632  1981-01-01 01:01   lib/arm64-v8a/libbbprepare.so
    22952  1981-01-01 01:01   lib/arm64-v8a/libbbpresent.so
   919160  1981-01-01 01:01   lib/arm64-v8a/libbbprobe.so
  1374336  1981-01-01 01:01   lib/arm64-v8a/libc++_bbrt.so
  1253544  1981-01-01 01:01   lib/arm64-v8a/libc++_shared.so
 89942552  1981-01-01 01:01   lib/arm64-v8a/libds1pc.so
  4117040  1981-01-01 01:01   lib/arm64-v8a/libdxvk2_android.so
  3199376  1981-01-01 01:01   lib/arm64-v8a/libdxvk_android.so
     4096  1981-01-01 01:01   lib/arm64-v8a/libfile_redirect_hook.so
 62417208  1981-01-01 01:01   lib/arm64-v8a/libgame_ds1.so
 72921912  1981-01-01 01:01   lib/arm64-v8a/libgame_ds2.so
     4392  1981-01-01 01:01   lib/arm64-v8a/libgsl_alloc_hook.so
    38704  1981-01-01 01:01   lib/arm64-v8a/libhook_impl.so
     4296  1981-01-01 01:01   lib/arm64-v8a/libmain_hook.so
  1101080  1981-01-01 01:01   lib/arm64-v8a/libpkgtool.so
  6275344  1981-01-01 01:01   lib/arm64-v8a/librexgpu-xenos.so
  9954888  1981-01-01 01:01   lib/arm64-v8a/librexruntime.so
    86952  1981-01-01 01:01   lib/arm64-v8a/libsouls_meta.so
     2003  1981-01-01 01:01   assets/ds3/bbport.default.ini
     1895  1981-01-01 01:01   assets/ds3/drivers/DRIVERS_NOTICE.txt
    49707  1981-01-01 01:01   assets/ds3/drivers/LICENSE-mesa.txt
  2705084  1981-01-01 01:01   assets/ds3/drivers/Turnip_Gen8_V39_Patched.zip
  2591380  1981-01-01 01:01   assets/ds3/drivers/Turnip_v27.0.0-R3.zip
      768  1981-01-01 01:01   assets/ds3/libbbaot.json
   108469  1981-01-01 01:01   assets/ds3/run-bionic.sh
```
Saída Gradle: `verifyReleaseEngines OK: 19 libs arm64-v8a + 5 assets DS3 confirmados em app-release.apk (175 MB)`.
Execução nativa de `libpkgtool.so --help` e presença de `libbbaot.so` (`124M`) no `nativeLibraryDir` confirmadas em hardware real no **AYN Odin 3**, **Poco X6 Pro** e **Retroid Pocket 5** (`Extrator de .PKG PS4 + AOT embutidos` validado na UI).

---

## 2. Triagem Completa de Discord (`discord/`) e Issues Abertas no GitHub (`Passo 2`)

Foram lidas 100% das **227 mensagens** de `discord/logs/mensagens_dark_souls.md`, todos os **20 arquivos `.zip` + 2 `.txt/.log`** em `discord/logs/dark_souls_logs/` e todas as **9 issues abertas** no GitHub (`#5, #8, #10, #12, #13, #17, #18, #19, #21`):

| Origem | Sintoma / Relato | Diagnóstico | Ação na `v0.6.2` |
|---|---|---|---|
| **Issue #21** (`Wolfbladelc`) & **Discord #226** (`Paulo Henrique`) | Impossível digitar o nome do personagem no **DS1 PC** (teclado não abre / trava na caixa de texto). | `ImeSinkView` 1×1 invisível não abria o IME de forma confiável sobre a `SurfaceView` em tela cheia; `enqueue_win_char` não enviava `WM_KEYDOWN/UP` nem `DIK_ESCAPE` via DirectInput8. | **Corrigido (`2709dfe`):** diálogo nativo `AlertDialog` + `EditText` (`SOFT_INPUT_STATE_ALWAYS_VISIBLE`), injeção Win32 + DirectInput8 (`A-Z`, `0-9`, `Enter`, `Backspace`, `Space`, `ESC`), botão `Enviar ESC` e botão discreto `⌨` no topo direito (oculto automaticamente no gameplay 3D). Validado no RP5 + respondido na `#21`. |
| **Issue #8** (`@pedrimhp777-oss`, Galaxy A25 / Mali-G68) | 1) Crash em `libGLES_mali.so` (`cmpbe_v2_compile_multiple_shaders`, pipeline #688) com `.xsh` antigo após troca de driver; 2) `EACCES` derrubando `GameActivity.onCreate` com `ds1.toml` read-only; 3) ZeroFG sem aviso explícito quando driver < Vulkan 1.3. | 1) `DriverRepository` limpava `internalDir/driver`, mas não removia `cache/shaders/shareable` (`.xsh`/`.vk.xpso`); 2) `GameConfig.save()` chamava `TomlLite.mergeWrite()` sem `runCatching`; 3) `PerformanceScreen` deixava selecionar presets ZeroFG sem alerta de Vulkan < 1.3. | **Corrigido (`68cc18c`):** limpeza automática de `cache/shaders/shareable` ao ativar/voltar driver (preservando `vulkan_driver_pipelines_*.bin`), `runCatching` no `GameConfig.save()`, e alerta visual explícito para ZeroFG em Vulkan < 1.3. Respondido na `#8`. |
| **Discord Log** (`Bonfire-logs-20261217-152037.zip`) | `ZipException: invalid compression method` ao importar ZIP do DS1 PC compactado com método não-DEFLATE (ex.: Deflate64/LZMA). | `ZipInputStream` do Android suporta apenas `STORED`/`DEFLATE`; erro cru confundia o usuário. | **Corrigido (`68cc18c`):** captura específica de `ZipException` exibindo orientação clara localizada (`pc_zip_unsupported_method` em PT-BR/EN/ES) para recompactar em ZIP padrão (Deflate) ou selecionar pasta extraída. |
| **Discord Logs (04–14/12, v0.4.3–0.4.5)** & **Issue #19** | `No function registered` por revisão de disco Xbox 360 incompatível (`Media ID != 23025213`), importação DS2 Disco 2, tradução externa quebrando drops. | Já endereçados na `v0.6.1` (validação `Media ID` + SHA-1 completo, suporte Disc 2, PT-BR embutido). | Monitorado (nenhuma regressão). |
| **Issues #5, #10, #12, #13, #17, #18** | Bugs visuais/drivers específicos (Mali-G57, S24 Ultra Xclipse, travas em dispositivos antigos, listagem recompsoftware.com). | Sem regressão na `v0.6.2`; ADPF e limpeza de `.xsh` beneficiam estabilidade geral. | Mantidas abertas aguardando feedback de usuários na `v0.6.2`. |

---

## 3. Novas Funcionalidades Entregues (`Passo 3` + ADPF)

### 3.1 Notificação Android de Atualização + Auditoria End-to-End do Auto-Updater (`a50fff3`)
- **`UpdateNotifier.kt`:** canal dedicado `bonfire_updates` (ID `60201`), ícone monocromático `ic_stat_bonfire.xml`, permissão `POST_NOTIFICATIONS` no `AndroidManifest.xml` com solicitação única respeitosa no Android 13+, notificação `BigTextStyle` com `PendingIntent` abrindo diretamente o diálogo de atualização no `LauncherActivity` (`onCreate` e `onNewIntent`).
- **Auditoria e correção do `AppUpdater.kt`:** corrigido `parseMultilingualNotes()` para reconhecer cabeçalhos com emoji usados na `v0.6.1` (`## 🇧🇷 Português (BR)`, `## 🇺🇸 English`, `## 🇪🇸 Español`); adicionada comparação secundária por `extractVersionCode()`; fatorado `parseReleasesJson()` coberto por `AppUpdaterTest.kt`.
- **Botão QA na aba Depuração:** permite simular versão `v0.4.5` contra a API real do GitHub Releases para validação end-to-end.
- **Prova real em hardware (Retroid Pocket 5):** ao acionar o teste na `v0.6.2` contra a API real do GitHub, o app detectou `v0.6.1`, abriu o diálogo com changelog PT-BR e postou a notificação real confirmada via `dumpsys notification`:
  - `pkg=com.dfdx047.bonfire id=60201 channel=bonfire_updates` — título `"Atualização do Bonfire disponível: v0.6.1"`, `BigTextStyle`, `PendingIntent` funcional.

### 3.2 Conquistas (Troféus PS4) do Dark Souls III (`fadb3e7`)
- **`Ds3Trophies.kt`:** catálogo oficial completo dos **43 troféus PS4** de Dark Souls III (`0..42`: 1 Platina, 3 Ouro, 13 Prata, 26 Bronze — **1350 pts**), integralmente traduzido em PT-BR / EN / ES.
- **Extração de ícones oficiais do dump do usuário:** parser binário TRP v3 extraindo automaticamente `TROP000.PNG..TROP042.PNG` não-criptografados (`flag == 0`) de `sce_sys/trophy/trophy00.trp` para `cache/ach_icons/ds3/<id+1>.png`.
- **Detecção ao vivo e retroativa + Platina automática:** tailer em `Ds3GameActivity.kt` captura `Runtime: trophy <id> unlocked` do stdout (`ds3_last.log`), persiste em `user_data/ds3/achievements/CUSA07439.toml`, dispara `AchievementToastBanner` (com som + rodapé condicional `StationZCloudBridge`), sincroniza `conquistas.json` na hora e desbloqueia automaticamente a Platina (`id 0`) quando os 42 demais troféus forem conquistados.
- **UI & Station-Z Cloud:** chip `DS3` na aba Conquistas (navegável via L1/R1), pontuação `pts` e caminho `user_data/ds3/achievements` incluído no `SAVE_PATHS` do `AndroidManifest.xml`.
- **Prova real em hardware (AYN Odin 3):** extração automática dos 43 ícones de `trophy00.trp` + importação retroativa de 2 conquistas reais (*Iudex Gundyr* e *Abraçar a Chama* — `2/43 · 30/1350 pts`) confirmadas na aba Conquistas.

### 3.3 ADPF (Android Dynamic Performance Framework) em Todos os 4 Jogos (`79e1f92`)
- **`AdpfController.kt`:** controlador unificado integrando:
  1. `PerformanceHintManager.Session` (API 31+) com descoberta dinâmica de TIDs de trabalho do processo (`native` / render / GPU / áudio), reporte periódico de `reportActualWorkDuration()` e `updateTargetWorkDuration()` dinâmico ao trocar alvo de FPS;
  2. `GameManager.setGameState()` (API 33+) transicionando `MODE_NONE` → `LOADING` → `GAMEPLAY_UNINTERRUPTIBLE` ao iniciar renderização 3D;
  3. `PowerManager` thermal listener + `getThermalHeadroom(10)` (API 30+) com fallback gracioso em dispositivos sem suporte a hint session.
- **Integração completa:** `GameActivity.java` (DS1 & DS2 Xbox), `PcGameActivity.kt` (DS1 PC, com novo `nativeFrames()` / `present_count()` em `pc/runtime/`), e `Ds3GameActivity.kt` (DS3 PS4). Coberto por `AdpfControllerTest.kt`.

---

## 4. Matriz de Validação em Hardware Real (`Passo 4`)

Instalado via `adb install -r APK/versao-jogavel/Bonfire-v0.6.2.apk` em todos os **4 aparelhos** da bancada (`versionCode=16`, `versionName=0.6.2`). Odin 2 Mini (`192.168.1.68`) permaneceu 100% intocado; AYN Odin 3 manteve `fan_mode=4` o tempo todo; DS3 não foi testado no Xiaomi Mi A3 conforme instrução.

| Aparelho | GPU / API | DS1 Xbox (3D) | DS2 Xbox (3D) | DS1 PC / DXVK (3D) | DS3 PS4 (3D) | ADPF (`app.log`) | Órfãos / Saves |
|---|---|---|---|---|---|---|---|
| **AYN Odin 3** (`192.168.1.247`) | Adreno 830 / API 35 | Undead Asylum limpo, **0 underruns** (`-30.8 dB`) | Altar Encantado limpo, **0 underruns** (`-31.8 dB`) | Blighttown **96.9 FPS** (`10.3 ms`), botão `⌨` oculta no 3D | Cemetery of Ash **60.0 FPS** (`16.7 ms`, `1% 16.9 ms`) + Conquistas DS3 (`2/43`) | `hint=true tids=12` em **todos os 4 jogos** (`headroom 0.35–0.46`) | **0 órfãos** · 35/35 íntegros (`fan_mode=4`) |
| **Poco X6 Pro** (`192.168.1.212`) | Mali-G615 / API 36 | Undead Asylum limpo, **0 underruns** (`-30.1 dB`) | Altar Encantado **29–31 FPS** (`34.0 ms`), **0 underruns** | Blighttown **45.0 FPS** (`22.2 ms`) | Cemetery of Ash **22 FPS** (`45.6 ms`) c/ `libVkLayer_bonfire_mali.so` | `hint=true tids=12` (DS1/DS1 PC/DS3), `headroom 0.31–0.52` | **0 órfãos** · 19/19 íntegros |
| **Retroid Pocket 5** (`192.168.1.89`) | Adreno 650 / API 33 | Undead Asylum limpo, **0 underruns** (`-35.9 dB`) | Altar Encantado **30–31 FPS** (`33.4 ms`), **0 underruns** | Blighttown **46.3 FPS** (`21.6 ms`) + **Diálogo Teclado `⌨` validado** | Cemetery of Ash **25 FPS** (`40.7 ms`) | Fallback gracioso `api=33 thermal=NONE` em **todos os 4 jogos** | **0 órfãos** · 23/23 íntegros + Auto-Updater & Notificação validados |
| **Xiaomi Mi A3** (`192.168.1.136`) | Adreno 610 / API 37 | Undead Asylum **28–30 FPS**, **0 underruns** (`-29.7 dB`) | Boot/Title/Load **30 FPS**, **0 underruns** (`-51.1 dB`) | Blighttown 3D limpo (title **30.0 FPS**) | *(não testado por regra)* | `api=37 headroom 0.15–0.27` em **todos os 3 jogos** | **0 órfãos** · 18/18 íntegros |

### Integridade dos Saves (`build/lab/saves-v0.6.2-backup/MD5SUMS_PRE.txt`)
- **95/95 arquivos presentes e íntegros (0 ausentes, 0 corrompidos)** nos 4 aparelhos após toda a bateria de testes. As únicas alterações de hash ocorreram nos caches Vulkan esperados (`vulkan_driver_pipelines_*.bin`) e no autosave normal do DS3 no RP5 ao carregar o mundo 3D.
- Todos os 4 aparelhos foram encerrados via `am force-stop com.dfdx047.bonfire`, com **0 processos ativos** (`bonfire`, `:game`, `:ds3`, `bbprobe`, `bbrt`).

---

## 5. Commits da Hotfix `v0.6.2`
1. `f029c17` — `build(release,ds3): travar empacotamento completo de motores e adicionar verifyReleaseEngines`
2. `2709dfe` — `fix(ds1-pc): corrigir teclado para nome do personagem e adicionar ESC/DirectInput (#21)`
3. `68cc18c` — `fix(drivers,config,import): limpar caches .xsh/.vk.xpso na troca de driver, proteger TOML read-only e avisar ZeroFG/ZIP (#8)`
4. `a50fff3` — `feat(updater): notificacao de atualizacao Android e auditoria completa do auto-updater`
5. `fadb3e7` — `feat(ds3): implementar conquistas (trofeus PS4) do Dark Souls III integradas ao Bonfire e Station-Z`
6. `79e1f92` — `feat(adpf): integrar ADPF (PerformanceHintSession, GameState e Thermal API) em todos os jogos`
7. `ec9807e` — `chore(release): bump versionName 0.6.2 (versionCode 16)`
