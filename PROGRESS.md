# PROGRESS — DarkSoulsAndroid (trabalho autônomo)

> Memória do trabalho autônomo. Se a sessão reiniciar, continuar a partir daqui.

## Atualização — Hotfix v0.6.2 (Blindagem Motor DS3, Conquistas DS3, Notificação de Atualização, ADPF em Todos os Jogos e Triagem Discord/Issues — 2026-12-17)

- **Relatório completo:** [`reports/15-hotfix-0.6.2-motor-ds3.md`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/reports/15-hotfix-0.6.2-motor-ds3.md).
- **Release APK final:** [`APK/versao-jogavel/Bonfire-v0.6.2.apk`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/APK/versao-jogavel/Bonfire-v0.6.2.apk) (**175 MB**, `versionCode=16`, `versionName=0.6.2`, cert SHA-256 `1a7325cf…3fa9f532`, APK SHA-256 `f2c33600a6e66be36ae63a0330f7c1bca07bd6b57305b2f4dfbe79428e1b1f7e`, paridade `493/493/493`, testes unitários 100% verdes, `verifyReleaseEngines OK: 19 libs arm64-v8a + 5 assets DS3 confirmados`, incluindo **`libbbaot.so`** ARMv8.0-A universal + **`libpkgtool.so`** extrator nativo de `.PKG` PS4 + `assets/ds3/libbbaot.json`).
- **Commits aplicados:**
  - `f029c17` — Blindagem de Release: `discord/` no `.gitignore`, regra crítica em `AGENTS.md`/`CLAUDE.md`, flags obrigatórias em `assembleRelease`, `BONFIRE_REQUIRE_MALI_LAYER=1`, `merge*JniLibFolders` dependendo de `packageDs3Runtime`/`stripDs1PcLibs`, e task automática `verifyReleaseEngines`.
  - `2709dfe` — Fix Issue #21 / Discord #226 (DS1 PC teclado para nome do personagem): diálogo nativo `AlertDialog` + `EditText`, botão `⌨` no topo direito (oculto no 3D), botão `Enviar ESC`, injeção Win32 (`WM_KEYDOWN/CHAR/KEYUP`) + DirectInput8.
  - `68cc18c` — Fix Issue #8 & Discord ZIP: limpeza de `cache/shaders/shareable` (`.xsh`/`.vk.xpso`) ao trocar driver, `runCatching` no `GameConfig.save()` para TOML read-only (`EACCES`), aviso explícito de ZeroFG em Vulkan < 1.3, e erro claro para ZIP DS1 PC com método não-DEFLATE.
  - `a50fff3` — Notificação Android de atualização (`UpdateNotifier`, canal `bonfire_updates`, `POST_NOTIFICATIONS`, tap abre diálogo) + auditoria/correção do `AppUpdater` (parser de notas com emoji + comparação secundária por `versionCode`) + botão QA na aba Depuração + `AppUpdaterTest`.
  - `fadb3e7` — Conquistas (43 troféus PS4) do Dark Souls III em PT-BR/EN/ES, extrator binário TRP v3 de ícones oficiais de `trophy00.trp`, detecção ao vivo + retroativa + Platina automática, toast in-game e sincronização no Station-Z (`conquistas.json` + `SAVE_PATHS`) + `Ds3TrophiesTest`.
  - `79e1f92` — **ADPF** (`AdpfController`: `PerformanceHintManager.Session`, `GameManager.setGameState`, `PowerManager` thermal listener/headroom) integrado em **todos os 4 jogos** (DS1 Xbox, DS2 Xbox, DS1 PC, DS3 PS4) + `AdpfControllerTest`.
  - `ec9807e` — Bump `versionName = "0.6.2"`, `versionCode = 16`.
- **Validação em hardware real (4 aparelhos):** instalado via `adb install -r` em **AYN Odin 3, Poco X6 Pro, Retroid Pocket 5 e Xiaomi Mi A3** (Odin 2 Mini intocado; DS3 não testado no Mi A3; Odin 3 `fan_mode=4` mantido):
  - **DS3 PS4 3D:** Odin 3 `60.0 FPS` (`16.7 ms`), Poco X6 Pro `22 FPS` (camada Mali), RP5 `25 FPS`; conquistas DS3 (`2/43`, ícones reais do `.trp`) validadas no Odin 3.
  - **DS1 PC 3D:** Odin 3 `96.9 FPS`, Poco X6 Pro `45.0 FPS`, RP5 `46.3 FPS` (+ diálogo `⌨` validado), Mi A3 3D limpo (title `30.0 FPS`).
  - **DS1 Xbox 3D:** todos os 4 aparelhos em 3D limpo (Mi A3 `28–30 FPS`), **0 underruns** de áudio em todos os 4.
  - **DS2 Xbox 3D:** Odin 3, Poco X6 Pro (`29–31 FPS`) e RP5 (`30–31 FPS`) no Altar Encantado; Mi A3 boot/title/load `30 FPS`; **0 underruns** de áudio em todos os 4.
  - **ADPF:** confirmado ativo em todos os jogos nos 4 aparelhos (`hint=true tids=12` no Odin 3 e Poco X6 Pro; fallback gracioso no RP5 e Mi A3).
  - **Auto-Updater + Notificação Android:** validado contra API real do GitHub no RP5 (`id=60201 channel=bonfire_updates` via `dumpsys notification`).
  - **Higiene & Saves:** **95/95 saves íntegros** (`0 ausentes`), **0 órfãos** (`:game`/`:ds3`/`bbprobe`) após `am force-stop` em todos os 4 aparelhos.
- **GitHub:** issues `#21` e `#8` respondidas após validação real; commits enviados para `main` e GitHub Release `v0.6.2` criada como **`--draft`** com `Bonfire-v0.6.2.apk` anexado.

## Atualização — Auditoria Zero-Trust v0.6.1, Station-Z Cloud, PR #20 e Issues (2026-12-17, branch dev/bonfire-0.5)

- **Relatório completo:** [`reports/14-auditoria-neon-high.md`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/reports/14-auditoria-neon-high.md).
- **Release APK final:** [`APK/versao-jogavel/Bonfire-v0.6.1.apk`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/APK/versao-jogavel/Bonfire-v0.6.1.apk) (**123 MB**, `versionCode=15`, `versionName=0.6.1`, cert SHA-256 `1a7325cf…3fa9f532`, APK SHA-256 `8b7c3cd75f4579381e2dff247f8ebbf52c71286d67a3b69da7e1d3f408e0c7f3`, paridade `481/481/481`, testes unitários 100% verdes).
- **Commits locais aplicados (6 commits granulares):**
  - `1c0f2cd` — DS1 PC: `WM_QUIT` em `u32_PostQuitMessage`, integração completa de `GameOverlay`, `quitToBonfire()` salvando e encerrando limpo (0 órfãos, sem aviso de saída incorreta, sem tela preta no relançamento), aba dedicada **Gráficos PC** no menu lateral, orientação PC e `killGameProcess()` antes de abrir jogos não-PS4.
  - `5d31bf7` — Saves & Import: caminhos reais em `SaveManager` (excluindo DLC 1,1 GB do DS2 e caches), preservação de `saves/` no DS1 PC, validação de cabeçalho ZIP (`PK`) e STFS Title ID (`0x465307E4`) em `ImportValidator`, busca de DLC em `<appDir>/ds2/dlc` no `souls_app.h`.
  - `6f83b4f` — DS3 & UI: detecção de `sce_module/`, DLC1/DLC2 e `versionMismatch` de AOT, `17 = Português (BR)` no `Ds3Config`, fix do corte de `SAIR` em retrato estreito (Poco X6 Pro), subtítulo dinâmico `Port de PC (DXVK)` na capa esquerda, chip `DS3` em `GamesScreen` e `DBZ3_COLLECT_UNREGISTERED` restrito a `BuildConfig.DEBUG`.
  - `68b22df` — **Station-Z Cloud Kit** (`StationZ-Kit-Nuvem-2026-12-07.zip` auditado como 100% seguro): integrado como módulo-fonte `:stationz-cloud` (sem `.aar` binário), `SAVE_DIR`/`SAVE_PATHS`/`SAVE_EXCLUDE` protegendo caches e DLC DS2, `StationZCloudBridge` (exportação atômica de `conquistas.json` + merge sem perda no restore), `StationCloudGate` no `LauncherActivity` e rodapé condicional no `AchievementToast`.
  - `d7a3922` — Melhorias complementares do **PR #20** (`Co-authored-by: Guilherme Augusto Paim`): `Media ID` na aba Jogos, comparação SHA-1 completo e `AppLog.w` na importação.
  - `69d3bc7` — Correções da **issue #8**: limpeza de `internalDir/driver` em `DriverRepository.useSystem()` + fallback de `activeDriverName()`, e deduplicação de chaves por escopo em `TomlLite.mergeWrite()`.
- **Validação em hardware:** instalado via `adb install -r` em **Odin 3, Poco X6 Pro, Mi A3 e RP5** (RG Cube offline; Odin 2 Mini e Honor intocados). 3D validado no RP5 (DS1 PC 45,5–51,5 FPS + `quitToBonfire` + relançamento), Poco X6 Pro (DS3 20–21 FPS, DS2 29–30 FPS + DLC, DS1 30 FPS, 0 underruns, 31,9 °C), Mi A3 (DS1 PC DXVK 1.9.2b 3D PT-BR, DS2 30 FPS + DLC, 0 underruns) e Odin 3 (DS2 3D pré-lock, `fan_mode=4` preservado). **237/237 saves 100% MD5 MATCH**, **0 órfãos** em todos os aparelhos.
- **GitHub:** PR #20 revisado e comentado; issues `#5, #8, #11, #13, #14, #15, #16, #17, #18, #19` respondidas com dados validados. **Sem `git push` e sem `gh release`.**

## Atualização — Fechamento da Release Bonfire v0.6.0 (2026-12-13, branch dev/bonfire-0.5)

- **Relatório final:** [`reports/13-validacao-final-saves-avancados.md`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/reports/13-validacao-final-saves-avancados.md) e fechamento em [`reports/07-validacao-issues-e-release.md`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/reports/07-validacao-issues-e-release.md).
- **Release APK final:** `APK/versao-jogavel/Bonfire-v0.6.0.apk` (**122 MB**, `versionCode=14`, `versionName=0.6.0`, cert SHA-256 `1a7325cf…3fa9f532`, APK SHA-256 `d6d541dd6a1185cee2a30abc03d920a1b0291a13334e37583fdc645a620aac40`, `libVkLayer_bonfire_mali.so` SHA-256 `b9427e6c1b9a8e2d87acd4b2b270c21358c2ac660c4feed2cd70b59f6aef7259`).
- **Correções finais integradas (`acc34d8`, `170fd97`):** viewport/controles em DeX/janela livre `1080x1080` (#14), retorno direto do Voltar em Configurações para a Home, captura de log do DS3, preset `MALI_LOW` embutido (sem necessidade de `ds3_env.txt`), fix de passes de sombra `4096x4096`/`ErrorDeviceLost`/ANR no menu lateral `:ds3` (Poco X6 Pro), e fix de `SIGSEGV` em `DebugUtils` na `libVkLayer_bonfire_mali.so` (RG Cube Mali-G57 r40p0).
- **Validação nos 5 aparelhos da bancada:**
  - **Odin 3 (`fan_mode=4`):** DS3 a **60 FPS** (`16,7 ms`, `1% 16,8–16,9 ms`) estável por **5 min** (`VmRSS` `:ds3` `241 MB`, saída limpa com **0 órfãos**); DS2 Xbox `2560x1440` estável por **5 min** (**25–26 FPS** inicial / `17 FPS` `t300`, `VmRSS 1,11→1,38 GB`, **0 underruns** estacionários); DS1 Xbox `2560x1440` a **27–29 FPS** (`0 underruns`, filme `1080p`); DS1 PC `60,0 FPS` com HUD limpo e artefato 3D conhecido no driver stock Qualcomm `0.891.7`.
  - **Poco X6 Pro (`Mali-G615`):** DS1 Xbox **30 FPS** (`960x540 → 720p`, Undead Asylum limpo fechando #5/#11, **0 underruns**); DS2 Xbox **25–30 FPS** (**0 underruns**); DS3 `MALI_LOW` **16 FPS** (`63,6 ms`, **0 underruns**, Quit Game **0 órfãos**).
  - **Xiaomi Mi A3 (`Adreno 610`):** DRS ativo de verdade (`75% → 50%` `640x360`) em DS1 (**26–27 FPS**) e DS2 (**23–25 FPS**), **0 underruns**; DS1 PC menu `60,0 fps`.
  - **Retroid Pocket 5 (`Adreno 650`):** DS1 PC `DXVK 2.7.1` + `Turnip 26.99.99` a **47,9–53,1 FPS** em Undead Asylum.
  - **Anbernic RG Cube (`Mali-G57 r40p0`):** DS1 PC a **39,2–42,2 FPS** limpo; DS3 boota até Cemetery of Ash sem `SIGSEGV` (**0 underruns**), limitado por driver/GPU a `10–11 FPS` com quadrado sólido verde-oliva.
- **Upgrade e saves:** todos os 5 aparelhos atualizados para `v0.6.0` (release `install -r` no Poco/RG Cube/Mi A3; migração segura `BonfireHold` no Odin 3/RP5), **109/109** arquivos de save validados contra `MD5SUMS.txt` (`mismatches=0`), todos parados e em temperatura amena, Odin 2 Mini intocado. **Sem push / sem release no GitHub.**

## Atualização — Pausa a pedido do desenvolvedor (2026-12-11, branch dev/bonfire-0.5, HEAD 026685b)

- **Relatórios completos:** `relatorios/2026-12-11_estado-geral-e-pendencias.md` (tudo, aparelhos, issues, como
  retomar) e `relatorios/2026-12-11_ds3-mali-camada-vulkan.md` (camada Mali).
- **DS3:** Odin 3 jogável a 1080p60 pelo Bonfire. Poco (Mali-G615) com imagem correta do título ao mundo, mas a
  11–12 FPS, limitado pela GPU; o Poco marcou 90 °C durante as medições, então é preciso medir de novo em frio.
  RG Cube sem teste. Mi A3 a 3–4 FPS, com imagem errada.
- **Launcher:** três capas (DS1/DS2/DS3); INICIAR, CONFIGURAÇÕES e SAIR funcionam por toque e por controle.
- **Pendentes:**
  - Poco a 30 FPS;
  - glifos e barra de brilho no Mali;
  - RG Cube;
  - recompilar a camada antes do APK e testar o DS3 pelo Bonfire no Poco;
  - decisão sobre o Mi A3;
  - issue #14 nova (overlay do DS1 no DeX).
- **Sem push e sem release** até o DS3 ficar jogável e a launcher estar completa. Nenhum jogo ficou rodando nos
  aparelhos.

## Atualização — Sprint final v0.6.0 autônoma (2026-12-10, branch dev/bonfire-0.5)

- **Release:** `APK/versao-jogavel/Bonfire-v0.6.0.apk` (0.6.0/14, mesma chave, sha256 `51e73510…`), instalado com
  `adb install -r` nos 5 aparelhos; saves iguais antes e depois. Nada enviado ao GitHub.
- **DS3** (`reports/08`): recompilado no PC; boot até o jogo no Odin 3 (~14 FPS). Não embutido (4–7 semanas).
- **DS1 PC** (`reports/09`): troca automática do overlay, PT-BR por sobreposição (sem pacote real), DXVK automático
  (RP5 47→52 FPS), vazamento de ~7–9 MB/min corrigido, logs `[DFD-*]` só em depuração.
- **DS2** (`reports/10`): tradução assíncrona (pior travada 915→346 ms no Poco), espera da GPU dormindo, resolve sem
  memória no Turnip a6xx (Mi A3 DS2 20→24 FPS, DS1 24→28,6). Metas não atingidas: Mi A3 30 FPS, Poco 720p60, RG Cube
  sem espaço para o DS2.
- **Aparelhos:** configurações de teste devolvidas ao original; save original do DS2 de volta no Poco.
- **Pendentes:** autorização para push/release/issues; DS3 embutido; cache de shaders semente; pre-rotation.

## Atualização — Fase 4 completa e release v0.6.0 (2026-12-10, branch dev/bonfire-0.5)

- **Release:** `APK/versao-jogavel/Bonfire-v0.6.0.apk` (versionCode 14, mesma chave), no lugar da v0.5.0, que nunca
  foi publicada. Odin 3 DS2 60 FPS; Poco DS2 boot/menu/filme sem erro. Detalhes em `reports/07`.
- **ZeroFG** (`da30901`, patch 0215): presets Performance/Equilibrado/Qualidade e multiplicador 2x/4x. O 4x encadeia
  meios, porque o ZeroFG só interpola na fase 0,5. Odin 3: 30→118,6 FPS, 0 falhas.
- **DRS** (`3b5f25c`, patch 0216): opção "Resolução dinâmica", 360p até 540p/720p, pelo tempo de GPU contra o FPS
  base. Degraus 50/55/70/75/90/95/100: 60/65/80/85 dão uma linha de brilho no bloom do DS2, com ou sem DRS.
  Funciona com ZeroFG. Teste de varredura: `souls_drs_test_sweep_s`.
- **DS1 Xbox 1080p** (`7587f4a`, `src/ds1_render_size.cpp`): 960x540 a 2x. HUD e menus certos no Odin 3.
- **Poco:** o save do DS2 restaurado por `adb` estava sem acesso para o app. Corrigido (chmod), e o save conferido.
- **Pendentes:**
  - Aprovação para push, release no GitHub e respostas às issues #7/#9/#10 (textos em `reports/07`).
  - #10 itens 5/6 (shaders assíncronos), pre-rotation, codegen x64.
  - DRS num aparelho que precise descer (Mi A3: pedir antes).

## Atualização — Plano mestre, Fases 2–6 e release v0.5.0 (2026-12-10, branch dev/bonfire-0.5)

- **Release:** `APK/versao-jogavel/Bonfire-v0.5.0.apk` (versionCode 13, mesma chave do 0.4.5). `adb install -r` nos 5
  aparelhos com saves preservados. FPS iguais à base: Odin 3 DS2 60, Mi A3 DS2 20,4, Poco DS2 29 (teto 30),
  RG Cube DS1 PC 40–42, RP5 DS1 PC 47–48. Detalhes em `reports/07`.
- Feito nesta etapa: preset Mali (`b5e4aab`), DS2 1080p (`88f1beb`), log P2 (`50e4e1f`, patch 0214), /RTC do DS1 PC
  (`4401928`), áudio do DS2 (`f47dc08`), fixação de núcleos (`da34d10`), DS2 itens 1/2/9 (`4c36c45`), chip DS3.
- Relatórios 00–07 em `reports/`. DFDRecomp: front end x64 em `fe981f8` (o x32 gera saída idêntica).
- **Issues (2026-12-10, autorizado):** #7 e #9 respondidas e fechadas; #5, #8 (ripple corrigido, travamento G68 não),
  #10, #11, #12 e #13 respondidas e abertas. As correções citadas saem na v0.6.0 (branch ainda não publicada).
- Adiados (com análise): ZeroFG 3x, DRS, DS2 itens 5/6 (shaders assíncronos, #10), pre-rotation, codegen x64.

## Atualização — Plano mestre, Fase 0/1 (2026-12-09, branch dev/bonfire-0.5)

- Relatório: `reports/00-git-adb-issues-logs.md` (bancada, 6 issues × 19 logs, padrões P1–P8, bloqueios).
- DS1 PC: build reproduzível (`-Pds.buildDs1Pc=true`), launcher completo, INI mesclado e logs de debug opcionais.
- DS1 PC no Odin 3: crash FSE corrigido (`5d501c8`), 60 FPS no mundo. Driver Qualcomm corrompe depth → Turnip T30 limpo (`aeaadd4`).
- RP5: driver de sistema Vulkan 1.1 → aviso em vez de SIGABRT (`b87edef`). Com Turnip R2, 48 FPS.
- Issues: #7/#9 validação de Title ID (`ca69ea9`), #8 ripple (`e4db63f`) + log de pausa P3 (`8f65024`), #10 spam P2 (patch 0210, `b1cc7bd`).
- Nenhuma issue respondida (falta validar nos aparelhos dos relatos).
- Pendentes: Mi A3/RG Cube offline; Poco precisa aprovar instalação USB; decisão de licença GPL (Fases 2 e 5);
  P5/P6 no Mali; otimização de CPU por draw; Fases 2–6.

## Atualização — Port DS1 PC (DFDRecomp + DXVK, 2026-12-05)

> **APK atualizado:** [DarkSoulsAndroid-PC-test.apk](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/APK/teste/DarkSoulsAndroid-PC-test.apk) (194 MB).
> **Handoff completo:** [HANDOFF_DS1_PC.md](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/HANDOFF_DS1_PC.md).

- **Desbloqueio 60 FPS implementado (pendente benchmark no aparelho):**
  - `pc/runtime/ds1_android_jni.cpp`: aplica `DS1_PC_UNLOCK_FPS` / `DS1_PC_FPS_CAP` e resolução da launcher sobre `DarkSouls.ini`.
  - `pc/runtime/ds1_overrides.cpp`: bypass em `sub_00645560` e `sub_006455D0` (`CSFlipper`) + `dt` dinâmico por frame (`0x011E7E90` float / `0x011E7CF0` double) via override de `sub_00F91770`.
  - `pc/runtime/ds1_d3d9.cpp`: frame pacer por `sleep_until` em `Present` e remoção do trace `[DS1-3D-TRACE]`.
- **Estado de teste:** `adb devices -l` não detectou o Xiaomi Mi A3 (nem outro aparelho) conectado neste momento; aguardando conexão USB/ADB para instalar e medir FPS no Mi A3 e RG Cube.

## Atualização `0.4.1-test-ds1-ds2` (2026-12-02 20:28 UTC) — Otimização Mali (RG Cube) + Dark Souls II (RG Cube e Mi A3)

> **APK atualizado:** `APK/teste/DarkSoulsAndroid-0.4.1-test-ds1-ds2.apk` (125 MB, `versionCode=7`, instalado nos 3 aparelhos).
> **Commits:** SDK `31b19bb` (`perf(mali): avoid geometry shaders and disable separate present queue by default`) + raiz `9bedbad` (`perf(mali,ds2): enable Mali Valhall GPU optimizations, DS2 selective rt_direct, and bump to 0.4.1`).

### Causas raiz descobertas e corrigidas
1. **Por que o Anbernic RG Cube (Mali-G57 MC4) rodava pior que o Mi A3 na `0.4.0`:**
   - **Drop de 50% dos frames na tela (`souls_separate_present_queue = true`)**: a Mali-G57 expõe `queueCount = 2`; apresentar na fila 1 separada deixava o Command Processor (fila 0) atropelar o present, cortando o `presented_fps` pela metade (`19,1 → 9,5 FPS` na tela no DS1, `10,5 → 5,4 FPS` na tela no DS2!). **Corrigido** definindo `souls_separate_present_queue = false` por padrão em `vulkan_presenter.cpp`.
   - **4× MSAA forçado na Mali**: a Mali-G57 só suporta `{ 1x, 4x, 8x }` (não tem 2x MSAA). Como `souls_host_2x_as_1x` estava ativo apenas para `lowAdreno`, todo alvo 2x MSAA subia para **4× MSAA** na Mali (4× pixels e 4× passes de sample-mask em cada transfer!). **Corrigido** ativando `souls_host_2x_as_1x`, `render_target_7e3_as_r11g11b10`, `dbz3_render_into_texture`, `dbz3_resolve_dedupe`, `vsync = false`, `mailbox = true` e `swordman_ps_fp16 = true` (FP16 2× nativo em Mali Valhall) para `isMali`.
   - **Geometry shaders ativos na Mali**: `primitive_processor.cpp` evitava geometry shaders só em Qualcomm/Turnip; estendido para ARM Mali (`0x13B5`), incluindo `rectangle_lists`.
   - **Supersampling desperdiçado no RG Cube**: a tela `720×720` exibe `720×405` em 16:9, mas o preset padrão `LIGHT` renderizava `960×540`. Ajustado `recommendedPreset()` para `MINIMUM` (`640×360`) em Mali-G57/G68/G77/G78 e `LIGHT` (`540p`) em Mali-G610+/Immortalis.
2. **Dark Souls II muito mais rápido no Mi A3 e RG Cube sem iluminação arco-íris:**
   - Bissecção de `dbz3_rt_direct` provou que o arco-íris vinha de `dbz3_rt_dc_base0_to_pitch16 = false` (que descartava a leitura `D0@0 pitch16 → C0/C3@0 pitch16` do G-buffer). Reativando `dbz3_rt_direct = true`, `dbz3_rt_direct_drop_transfers = true`, `dbz3_rt_dc_base0_to_pitch16 = true`, `dbz3_rt_dc_other = true` (mantendo `keep_cc/cd/dd = false`) e `spirv_ps_relaxed_math = 9` / `spirv_vs_relaxed_math = 9` para DS2, a imagem permanece **100% fiel e sem arco-íris** enquanto derruba `transfer` de `36p → 5–7p` e `desenho` em >40%.

### Antes (`0.4.0`) vs Depois (`0.4.1`, out-of-the-box sem `cvars.txt`)

| Aparelho / Jogo | `0.4.0` (antes) | `0.4.1` (depois) | Ganho |
|---|---|---|---|
| **RG Cube — DS1 P1** (`360p` padrão; modo Equilíbrio) | `19,1 FPS` jogo / **`9,5 FPS` na tela** (`540p` default) · `24,2 / 12,1` (`360p`) | **`30,0 FPS` jogo / `30,0 FPS` na tela** (`27,8 FPS` em `540p`!) | **+216% na tela** (30 cravados!) |
| **RG Cube — DS2 Things Betwixt** (`360p` padrão; modo Equilíbrio) | `10,5 FPS` jogo / **`5,4 FPS` na tela** (`gpu_ms=93,2`, `transfer=40,2ms/36p`) | **`19,7–21,0 FPS` jogo / `19,7–21,0 FPS` na tela** (`gpu_ms=48,3`, `transfer=1,6–5,4ms/5–7p`) | **+289% na tela** (~4× mais fluido, 0 arco-íris!) |
| **Mi A3 — DS2 Things Betwixt** (`360p`, Turnip T19) | `10,0 FPS` (`gpu_ms=62,6`, `desenho=43,7ms`, `transfer=6,1ms/36p`) | **`15,6–19,3 FPS`** (`gpu_ms=31,8–39,8`, `desenho=16,8–25,3ms`, `transfer=1,7ms/6–7p`) | **+56% a +93%** (0 arco-íris!) |
| **Mi A3 — DS1 P1** (`360p`, Turnip T19) | `26,9 FPS` (inalterado, 20 min estável) | `26,9 FPS` | Mantido |

---

## Relatório final — Sessão autônoma 2026-12-02

> **APK final de teste:** `APK/teste/DarkSoulsAndroid-0.4.0-test-ds1-ds2.apk` (125 MB, `versionCode=6`, `versionName="0.4.0-test-ds1-ds2"`, compilado com `-Pds.buildDs2=true` + ZeroFG v1.1.0, instalado nos 3 aparelhos).
> **`APK/versao-jogavel/` intocado.** Nenhum `git push` foi executado; todos os commits estão na branch `autonomous-work` (e `master` em `Xbox360-Patches`).

---

### 1. Resumo por meta

| Meta | Status | Evidência objetiva |
|---|---|---|
| **Meta 1 — Crash ao instalar/trocar driver Vulkan** | **Concluída e validada nos 3 aparelhos** | Causa raiz corrigida em 4 frentes: processo `:game` zumbi morto ao sair/trocar driver (`onDestroy` + `DriverRepository.killGameProcess`), fallback automático para driver do sistema quando driver custom falha ou retorna 0 GPUs (testado com Turnip T19 no Odin 3 → marcador `.failed` + aviso no launcher), validação de compatibilidade (`validateCompatibility`: ELF ARM64, `minApi`, família GPU com `probe = true`), e cache de pipelines chaveado por `pipelineCacheUUID` + nome do driver. Validado em Odin 3, Mi A3 e RG Cube Mali. |
| **Meta 2 — Desempenho DS1 no Mi A3 (640x360, overlay ON)** | **Otimizado até o teto físico do Adreno 610 (26,9 FPS; p95 -17,5 ms; 1% low +76%) + 20 min estáveis** | **P1 (60 s)**: `23,7 → 26,9 FPS` (+13,5%), `min 21,7 → 26,2`, `1% low 9,6 → 16,9` (+76%), `p95 67,9 → 50,4 ms`, `p99 99,7 → 53,5 ms`, `max 135 → 69 ms`, `>50 ms 400 → 89` (-78%), `gpu_ms 25,6 → 23,2 ms`, `0 underruns` em 8.945 callbacks (P1+P2+P3). **P2 (60 s)**: `26,9 FPS`. **P3 (60 s)**: `25,3 FPS`. **Estabilidade contínua de 20 min em P1**: `26,6–27,1 FPS` estáveis do minuto 2 ao 20, `0` crashes, `0` erros Vulkan, `0` vazamento de memória (`VmRSS 1.314 → 1.311 MB`), `0 underruns` em 1.286 s de gameplay, `skin 43,3°C / bateria 33,4°C` sem thermal throttling. Após testar 4 drivers e 18 CVars/present fixes (regra dos 45 min), ficou provado o teto de hardware do Adreno 610 (fila Vulkan única `count=1`, 2.022 draws / 20 passes em `640x360`) sem baixar resolução ou desligar efeitos visuais. |
| **Meta 3 — Limitador real de FPS (30/60) + Frame Gen (ZeroFG v1.1.0)** | **Concluída e validada em DS1 e DS2 nos 3 aparelhos** | `souls_fps_limit` real (padrão `30 FPS` em todos os aparelhos; DS1 travado em 30, DS2 selecionável `30 / 60 / Ilimitado` com aviso de física) + `nativeSetDisplayRefreshRate` + ZeroFG v1.1.0 (`off / reallyzero / zero`, `Backend::kCompat` automático no Mali `0x13B5`, padrão OFF no Mi A3). Validado: Odin 3 120 Hz (`30→60` e `60→120`, `gerados:301 sem_gerar:0`), Mi A3 60 Hz (`reallyzero`, `gerados:58 sem_gerar:0`), RG Cube Mali 60 Hz (`backend=compat(mali)`, `30→60`, `gerados:151 sem_gerar:0`). |
| **Meta 4 — Dark Souls II do zero ao jogável** | **Concluída e validada pixel-perfect nos 3 aparelhos** | Build `-Pds.buildDs2=true` + 46 overrides indiretos em `ds2_overrides.toml` (43 estáticos + 3 thunks em runtime `0x8249EFF0`, `0x82F03A08`, `0x82F03A00`) → **0 crashes de `unregistered`**. Instalador automático STFS de DLC em `src/souls_app.h` monta o Compatibility Pack 4 (1,23 GB) com `0x00000000` nos 3 aparelhos. Bug de iluminação arco-íris (magenta/verde) bissectado e resolvido (`dbz3_rt_direct = false` e `spirv_*_relaxed_math = 0` para DS2). Imagem 100% limpa e fiel em Things Betwixt 3D no **Odin 3 (720p, 30/60/120 FPS)**, **RG Cube Mali (360p, 10,7 FPS)** e **Mi A3 Turnip T19 (360p, 10,1 FPS)** com `0 underruns`. |
| **Meta 5 — Compatibilidade nos 3 aparelhos (DS1 + DS2)** | **Concluída e validada nos 3 aparelhos** | **Odin 3 (Adreno 830)**: Qualcomm Vulkan 1.4.351 nativo confirmado como padrão recomendado (Turnip Gen8 é experimental; Qualcomm entrega `0,6–2,7 ms` GPU no DS1 e `6,3–10,4 ms` no DS2, 100% estável). **RG Cube (Mali-G57 MC4)**: driver nativo ARM Mali r40p0 Vulkan 1.3.0 roda DS1 (30 FPS / 60 com ZeroFG compat) e DS2 (10,7 FPS, imagem limpa) sem hacks de Adreno e sem PanVK. **Mi A3 (Adreno 610)**: Turnip T19 + preset otimizado `lowAdreno` para DS1 (`26,9 FPS`) e DS2 (`10,1 FPS`, imagem limpa). |
| **Meta 6 — Auditoria do Launcher + Biblioteca de Patches Xbox 360** | **Concluída** | Biblioteca criada em `/home/dfdx047/AndroidStudioProjects/Xbox360-Patches/` (**466 patches deduplicados**, 4 commits, linkada em `README.md`). Todas as 89 chaves TOML auditadas contra o C++: opção morta `aspect = "widescreen"` removida, `SaveManager.kt` corrigido para excluir `cache/` e `dlc/`, `validateCompatibility()` corrigido com `probe = true`, strings PT fixas localizadas (**paridade 272/272/272 em PT/EN/ES**), e todas as abas + menu in-game + editor de controles + retorno à Fogueira verificados visualmente. |

---

### 2. Aparelhos testados e estado de ambiente

| Aparelho | Serial (Wi-Fi ADB) | Android / SDK | SoC / GPU | Driver Vulkan ativo | Jogos instalados |
|---|---|---|---|---|---|
| **Xiaomi Mi A3** | `192.168.1.136:5555` | Android 17 (LineageOS 24) / SDK 37 | SM6125 (SD665) / Adreno 610 | Turnip T19 (`PurpleVK-public`, Vulkan 1.3.305) | DS1 + DS2 + Compatibility Pack 4 |
| **AYN Odin 3** | `192.168.1.203:5555` | Android 15 / SDK 35 | CQ8725S (SD 8 Elite) / Adreno 830 | Qualcomm nativo (Vulkan 1.4.351) | DS1 + DS2 + Compatibility Pack 4 |
| **Anbernic RG Cube** | `192.168.1.184:5555` | Android 13 / SDK 33 | Unisoc T820 / Mali-G57 MC4 | ARM Mali r40p0 nativo (Vulkan 1.3.0) | DS1 + DS2 + Compatibility Pack 4 |

- Checkpoints git `checkpoint-2026-12-02`: raiz `7cf49f1` (`autonomous-work`), `external/rexglue-sdk` `1324074`, `thirdparty/sdl3` `2e465e767`.
- Backup original dos saves em `build/lab/saves-2026-12-02/` (save DS1 do Mi A3 restaurado e conferido byte-a-byte via `md5sum`: `USER_DATA=41eede286f76f77d0362326bf343ed35`).
- Estado de tela/energia (`svc power stayon false`, `screen_off_timeout=60000`) restaurado nos 3 aparelhos ao final da sessão.

---

### 3. Tabelas de medições (antes / depois)

#### 3.1 Xiaomi Mi A3 — Dark Souls 1 (`640x360`, Turnip T19, overlay ON, `tools/bench.sh`, `SECS=60`)

Configuração vencedora gravada automaticamente em `GameConfig.kt` para `lowAdreno` (`adrenoNum in 1..639`, DS1): `vsync = false` (cadenciado por `souls_fps_limit = 30`), `vulkan_allow_present_mode_mailbox = true`, `render_target_7e3_as_r11g11b10 = true`, `dbz3_render_into_texture = true`, `dbz3_resolve_dedupe = true`, `souls_host_2x_as_1x = true`.

| Cenário (`SECS=60`) | FPS méd | Mín (1 s) | 1% low | Frame avg | p50 | p95 | p99 | Máx | >50 ms | GPU ms | Draws | Underruns |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **Baseline P1** (`base_p1`, v0.3.2) | 23,7 | 21,7 | 9,6 | 42,1 ms | 33,7 ms | 67,9 ms | 99,7 ms | 135 ms | 400/1432 | 25,6 ms | 2.306 | 0 / 3.032 cb |
| **Final P1** (`final_p1_60s`, v0.4.0) | **26,9** (+3,2) | **26,2** | **16,9** (+76%) | **37,1 ms** | 36,7 ms | **50,4 ms** (-17,5) | **53,5 ms** (-46,2) | **69 ms** (-66) | **89/1612** (-78%) | **23,2 ms** | 2.022 | **0 / 2.983 cb** |
| **Final P2** (`final_p2_60s`, giro 360°) | **26,9** | **26,0** | **16,1** | **37,2 ms** | 36,8 ms | **50,3 ms** | **54,6 ms** | **74 ms** | **87/1594** | **23,0 ms** | 2.025 | **0 / 2.980 cb** |
| **Final P3** (`final_p3_60s`, salão Asylum Demon) | **25,3** | **22,8** | **15,0** | **39,5 ms** | 35,5 ms | **64,1 ms** | **65,2 ms** | **71 ms** | **262/1517** | **23,9 ms** | 2.204 | **0 / 2.982 cb** |

- **Custo do overlay medido em P1 (Mi A3):**
  - Baseline (`vsync=true`): overlay ON `23,3 FPS` vs OFF `24,2 FPS` (~`0,9 FPS`).
  - Final (`vsync=false + mailbox`): overlay ON `27,0 FPS` (`gpu_ms=23,4`) vs OFF `27,1 FPS` (`gpu_ms=22,9`) (~`0,1 FPS`).
- **Drivers Vulkan comparados em P1 no Mi A3:**
  - Qualcomm sistema (`Vulkan 1.1.128`): trava a `0,1 FPS` (inutilizável).
  - **Turnip T19 (`PurpleVK-public`)**: `23,7–24,0 FPS` base / **`26,9 FPS` otimizado** (**melhor**).
  - Turnip T30: `23,0 FPS` (`gpu_ms=25,8 ms`).
  - Turnip v27.0.0-R2: `22,6 FPS` (`gpu_ms=42,2 ms`, 1,6× mais lento).
- **Variantes A/B testadas e descartadas no Mi A3 (com motivo):**
  - `swordman_ps_fp16 = true`: sob `vsync=false` caiu de `26,9 → 23,7 FPS` (`-3,1 FPS`, `gpu_ms 23,2 → 25,8 ms` por conversões extra em Adreno 610).
  - `souls_async_present = true` (4 ou 5 imagens): `22,4–24,2 FPS` (SurfaceFlinger FIFO `queueBuffer` bloqueia 22 ms mesmo após corrigir encadeamento de semáforos; com 3 imagens cai `presented_fps` pela metade).
  - `vulkan_mid_frame_submission_draws = 500`: `21,7 FPS` (`gpu_ms=27,7 ms`).
  - `souls_msaa_2x_as_1x = true`: `22,8 FPS`.
  - `IR3_SHADER_DEBUG=nopreamble`, `TU_DEBUG=gmem/sysmem`, `vulkan_dynamic_rendering=false`, `SOULS_SUSTAINED_PERF=0`: ganho nulo (≤ 0,2 FPS).
- **Sessão de estabilidade de 20 min no Mi A3 (DS1 P1, v0.4.0, 640x360, Turnip T19, overlay ON):**
  - **Resultado:** **APROVADA** — `0` crashes, `0` OOM, `0` erros/device lost Vulkan, **zero thermal throttling** (`27,1 → 26,8 FPS`), **zero vazamento de memória** (`VmRSS 1.314 → 1.311 MB`), **`0 underruns` durante todos os 1.286 s de gameplay** (único underrun no boot silencioso `-120 dB` antes do título).

| Tempo | FPS | GPU ms | VmRSS | Temp skin | Temp bateria | Status |
|---|---:|---:|---:|---:|---:|---|
| `t=2 min` | 27,1 | 23,4 ms | 1.305 MB | 40,9°C | 31,4°C | Estável |
| `t=6 min` | 26,9 | 22,9 ms | 1.304 MB | 41,9°C | 32,1°C | Estável |
| `t=10 min` | 26,7 | 23,7 ms | 1.303 MB | 42,5°C | 32,6°C | Estável |
| `t=14 min` | 26,8 | 23,7 ms | 1.304 MB | 42,9°C | 33,0°C | Estável |
| `t=18 min` | 26,8 | 23,0 ms | 1.309 MB | 43,2°C | 33,3°C | Estável |
| `t=20 min` | **26,8** | **23,0 ms** | **1.312 MB** | **43,3°C** | **33,4°C** | **Passou (0 crashes / 0 erros)** |

#### 3.2 AYN Odin 3 (Adreno 830, Qualcomm Vulkan 1.4.351, tela 120 Hz)

| Jogo / Modo | Resolução | FPS alvo / FG | FPS jogo | FPS exibido | GPU ms | Áudio | Visual |
|---|---|---|---:|---:|---:|---|---|
| **DS1** (Northern Undead Asylum) | 720p (`100%`) | 30 FPS (padrão) | **30,0** | **30,0** | 0,6–2,7 ms | 0 underruns | Limpo |
| **DS1 + ZeroFG (`reallyzero`)** | 720p (`100%`) | 30 → 60 FPS | **30,0** | **60,0** (`sem_gerar:0`) | 2,7 ms | 0 underruns | Limpo |
| **DS2** (Things Betwixt 3D, v0.4.0 final) | 720p (`100%`) | 30 FPS (padrão) | **30,0** (`max_frame_ms=33,4`) | **30,0** | **10,3–10,4 ms** | 8–15 vozes XMA, 0 underruns | **100% fiel (0 rainbow tint)** |
| **DS2** (Things Betwixt 3D) | 720p (`100%`) | 60 FPS | **60,0** (`max_frame_ms=18,0`) | **60,0** | 6,3–7,5 ms | 8 vozes XMA, 0 underruns | Limpo |
| **DS2 + ZeroFG (`reallyzero`)** | 720p (`100%`) | 30 → 60 FPS | **30,0** | **60,0** (`sem_gerar:0`) | ~10 ms | 0 underruns | Limpo |
| **DS2 + ZeroFG (`reallyzero`)** | 720p (`100%`) | **60 → 120 FPS** | **60,0** | **120,4** (`gerados:301 sem_gerar:0`) | ~7,5 ms | 0 underruns | Limpo |

- **Driver no Odin 3**: Qualcomm nativo (`Vulkan 1.4.351`) é o padrão recomendado. `TurnipSupport.java` classifica Adreno 830 (Gen8) como `EXPERIMENTAL`; testes com Turnip T19 falharam na criação de GPU física e acionaram corretamente o fallback automático para o driver Qualcomm do sistema com mensagem clara no launcher.

#### 3.3 Anbernic RG Cube (Unisoc T820 / Mali-G57 MC4, ARM Mali r40p0 Vulkan 1.3.0, tela 60 Hz)

| Jogo / Modo | Resolução | FPS alvo / FG | FPS jogo | FPS exibido | GPU ms | Áudio | Visual |
|---|---|---|---:|---:|---:|---|---|
| **DS1** (in-game) | 360p (`50%`) | 30 FPS (padrão) | **30,0** | **30,0** | ~18–22 ms | 0 underruns | Limpo |
| **DS1 + ZeroFG (`reallyzero`, `backend=compat(mali)`)** | 360p (`50%`) | 30 → 60 FPS | **30,0** | **60,0** (`gerados:150–151 sem_gerar:0`) | ~22 ms | 0 underruns | Limpo |
| **DS2** (Things Betwixt 3D, v0.4.0 final) | 360p (`50%`) | 30 FPS (padrão) | **10,5–10,7** | **10,5–10,7** | ~65 ms | 6 vozes XMA, 0 underruns | **100% fiel (0 rainbow tint)** |
| **DS2 + ZeroFG (`reallyzero`, `backend=compat(mali)`)** | 360p (`50%`) | 2× compat | ~10,5 | ~21 (`gerados:29 sem_gerar:0`) | ~65 ms | 0 underruns | Limpo |

- **Driver no RG Cube**: `DriversScreen` identifica corretamente `Spreadtrum T820 / Mali-G57`, mantém o driver Mali r40p0 nativo como padrão, exibe aviso de PanVK experimental e rejeita `.zip` Adreno/Turnip incompatíveis via `validateCompatibility()`.

#### 3.4 Xiaomi Mi A3 — Dark Souls II (`640x360`, Turnip T19, v0.4.0 final)

| Jogo / Modo | Resolução | DLC Compatibility Pack 4 | FPS jogo | GPU ms | Draws | Áudio | Visual |
|---|---|---|---:|---:|---:|---|---|
| **DS2** (Things Betwixt 3D) | 360p (`50%`) | Montado (`0x00000000` em 7,3 s) | **10,0–10,1** | 62,2–62,6 ms (`71p / 36 transfer`) | 765 | 6 vozes XMA, **0 underruns** | **100% fiel (0 rainbow tint)** |

---

### 4. Commits realizados e artefatos gerados

- **APK final de teste:** `APK/teste/DarkSoulsAndroid-0.4.0-test-ds1-ds2.apk` (125 MB, DS1 + DS2 + ZeroFG v1.1.0).
- **Commits em `external/rexglue-sdk` (`autonomous-work`):**
  1. `091f082` — `Finish 0199 queue lock perf print, custom Vulkan fallback, and UUID pipeline cache key`
  2. `013f7c3` — `fix(input): treat SoulsPad virtual PID 0xDF05 as synthetic gamepad`
  3. `bca3a0c` — `feat(vulkan): integrate ZeroFG v1.1.0 frame generation and present tuning`
- **Commits na raiz `DarkSoulsAndroid` (`autonomous-work`):**
  1. `bca9b99` — `Fix Vulkan driver switch crash, add compatibility validation and automatic system fallback`
  2. `0bd351f` — `feat(fps): add real FPS limiter, ZeroFG v1.1.0 controls, and DS1/DS2 GPU defaults`
  3. `9aaef52` — `feat(ds2): add 46 indirect call overrides and automatic STFS DLC installer`
  4. `c3d500e` — `fix(launcher): exclude cache/dlc from saves, probe GPU on driver validation, and localize strings`
  5. `9a50f7b` — `chore(build): bump version to 0.4.0-test-ds1-ds2`
- **Biblioteca de Patches Xbox 360 (`/home/dfdx047/AndroidStudioProjects/Xbox360-Patches/`, branch `master`):**
  1. `dbbaa4b` — `Add Xbox 360 ReXGlue patch library indexes, symptom/device guides, and agent rules`
  2. `35a8c27` — `Add Android base, audio, ARMv8.0 CPU, input, XAM/STFS/net, and codegen patches`
  3. `cf7069f` — `Add Vulkan, Adreno/Turnip, and Mali/PanVK graphics patches`
  4. `a36d538` — `Add performance, frame generation, and diagnostics patches`

---

### 5. Auditoria completa do Launcher (Meta 6): Opção → CVar/Pref → Efeito Verificado

Todas as **89 chaves** geradas por `GameConfig.toToml()` foram verificadas contra o código C++ (`src/` e `external/rexglue-sdk/`), todas as strings foram auditadas (**272/272/272 em PT/EN/ES**) e todas as telas foram validadas em aparelho real.

| Aba / Tela | Opção na UI | CVar TOML / Preferência | Efeito real verificado |
|---|---|---|---|
| **Desempenho** | Perfis gráficos (`Mínimo`..`Ultra`) | Aplica conjunto de `draw_resolution_*`, `present_effect`, `swap_post_effect`, `anisotropic_override`, `souls_fps_limit=30`, `souls_zerofg_mode=off` | Verificado; `recommendedPreset()` escolhe perfil por GPU (Adreno 830→Ultra, Mali→Leve, Adreno 610→Mínimo). |
| **Desempenho** | Taxa de quadros (FPS) | `souls_fps_limit` (`30` em DS1; `30/60/0` em DS2) | Verificado em DS1 e DS2 (`30,0` e `60,0 FPS` cravados no Odin 3). |
| **Desempenho** | Geração de quadros (ZeroFG) | `souls_zerofg_mode` (`off`/`reallyzero`/`zero`) + `dbz3_frame_interpolation` + `nativeSetDisplayRefreshRate` | Verificado nos 3 aparelhos (`30→60`, `60→120`, `backend=compat(mali)`). |
| **Desempenho** | Resolução interna (`360p`..`4K`) | `draw_resolution_scale_x/y`, `draw_resolution_percent` | Verificado (`640x360` no Mi A3/RG Cube; `1280x720` no Odin 3). |
| **Desempenho** | Medidor de FPS (`Off`/`Simples`/`Completo`) | `debug_overlay`, `debug_overlay_detail`, `debug_overlay_language` | Verificado em PT/EN/ES; custo medido (`0,1 FPS` no Mi A3 otimizado). |
| **Desempenho** | Upscaler (`Bilinear`/`CAS`/`FSR`) + Nitidez | `present_effect`, `present_cas_additional_sharpness`, `present_fsr_sharpness_reduction` | Verificado em `vulkan_presenter.cpp`. |
| **Desempenho** | Anti-aliasing (`Off`/`FXAA`/`FXAA Extreme`) | `swap_post_effect` | Verificado em `vulkan_presenter.cpp`. |
| **Desempenho** | Filtragem anisotrópica (`Jogo`..`16x`) | `anisotropic_override` | Verificado em `vulkan_texture_cache.cpp`. |
| **Desempenho** | Proporção (`Original`/`Esticar`) | `present_letterbox` (`aspect != "stretch"`), `souls_aspect` | Opção morta `widescreen` removida; `original`/`stretch` ativos. |
| **Desempenho** | Orientação do jogo | `AppPrefs` (`LANDSCAPE`/`PORTRAIT`/`AUTO`) | Aplicado em `GameActivity.onCreate()`. |
| **Desempenho** | Volume geral (`0–100%`) | `souls_volume` | Lido em `souls_app.h` / `AAudio`. |
| **Controles** | Controles na tela (`Auto`/`On`/`Off`), Direcional, Estilo, Ícones, Opacidade, Escala, Câmera delta/sensibilidade, Vibração tátil, Pausar em menus, Ocultar botões | `AppPrefs` + `ControlLayoutStore` + `ControlsEditorActivity` + `PadMapperActivity` | Verificado in-game no Odin 3, Mi A3 e RG Cube; editor visual e legenda Dark Souls 100% traduzidos em PT/EN/ES. |
| **Controles** | Zona morta (`0–50%`) e Vibração do controle físico | `left_stick_deadzone_percentage`, `right_stick_deadzone_percentage`, `vibration` | Lido pelo `sdl_input_driver.cpp`. |
| **Drivers** | Driver do sistema / Importar `.zip` / Download / Ativar / Excluir | `DriverRepository` (`files/driver/`, `active.txt`, `.failed`) | Verificado nos 3 aparelhos: rejeita incompatíveis (`probe=true`), mata `:game`, faz fallback limpo com aviso. |
| **Jogos** | Importar ISO/pasta, abrir pasta, excluir arquivos, DLC | `AppPaths` + `GameImporter` + `GamesScreen` | DS1 + DS2 detectados corretamente; strings localizadas. |
| **Sistema** | Tema (`Fogueira`/`Material You`), Modo escuro, Idioma (`Sistema`/`PT`/`EN`/`ES`) | `AppPrefs` + `AppCompatDelegate.setApplicationLocales()` | Troca ao vivo PT/EN/ES validada visualmente no Odin 3. |
| **Sistema** | Exportar / Importar Saves | `SaveManager.kt` (`files/ds1/`, `files/ds2/`) | Corrigido para excluir `cache/` (16 MB+ Vulkan) e `dlc/` do `.zip`. |
| **Sistema / Debug** | Logs detalhados, `dbz3_perf_logging`, Exportar logs, Modo seguro GPU (`souls_safe_gpu`), toggles avançados (`rtDirect`, `specShaders`, `clearTo1x`, `intoTexture`, `postLite`, `directResolve`, `directResolveFast`) | `log_level`, `dbz3_perf_logging`, `souls_safe_gpu`, `dbz3_*` | Todos lidos pelo runtime; `dbz3_rt_direct` e `spirv_*_relaxed_math` automaticamente protegidos para DS2. |
| **In-game** | Menu rápido de pausa + `Voltar à Fogueira` | `GameActivity` (`finish()` + `onDestroy()` mata `:game`) | Verificado no Odin 3 (`odin3_ds1_pause_menu.png` → `odin3_after_return_bonfire.png`, 0 processo zumbi). |

---

### 6. Problemas encontrados e resolvidos (e limitações conhecidas)

1. **Crash ao instalar/trocar driver Vulkan (Meta 1)**: processo `:game` continuava vivo após sair e mantinha o `dlopen()` do driver antigo; além disso, drivers incompatíveis travavam sem fallback e corrompiam o cache Vulkan. **Resolvido** matando `:game` no `onDestroy` e na troca de driver, validando ELF/API/família GPU (`probe=true`), adicionando fallback automático para o driver do sistema com marcador `.failed`, e chaveando o pipeline cache por `pipelineCacheUUID + driver`.
2. **Iluminação arco-íris (magenta/verde) no Dark Souls II (Meta 4)**: aparecia em Things Betwixt tanto no Odin 3 (Qualcomm) quanto no RG Cube (Mali). Bissecção controlada (`spec_texture_signs`, `8888_only`, `relaxed_math`, `drop_transfers`, `dbz3_rt_direct`) provou que **`dbz3_rt_direct = true`** descartava 30 das 34 transferências EDRAM/frame do G-buffer de iluminação diferida do DS2 (`transfer=0,06 ms/4p` → arco-íris vs `0,77 ms/34p` → perfeito). **Resolvido** desativando `dbz3_rt_direct` e `spirv_*_relaxed_math` exclusivamente para DS2 em `GameConfig.kt`, mantendo `dbz3_direct_resolve_texture = 1` (`atalho=41/f`) ativo.
3. **DS2 travando em chamadas indiretas e sem Compatibility Pack 4 (Meta 4)**: 43 alvos estáticos + 3 thunks dinâmicos adicionados em `ds2_overrides.toml` e instalador STFS automático adicionado em `souls_app.h` (`OnPostSetup()`).
4. **Dente-de-serra VSync no Mi A3 (Meta 2)**: `vsync = true` travava o ritmo em `33,3 / 50,0 ms` (`23,7 FPS`, `1% low 9,6`). Desabilitar VSync do guest (cadenciado por `souls_fps_limit = 30`) + `mailbox` + `7e3→r11g11b10` + `render_into_texture` + `resolve_dedupe` levou para **`26,9 FPS`** (`1% low 16,9`, `p95 50,4 ms`, `max 69 ms`). **Limitação conhecida (teto físico):** Adreno 610 com fila Vulkan única atinge teto em ~27 FPS em `640x360` com 2.022 draws/frame sem baixar resolução ou desligar efeitos.
5. **Bug em `SoulsAsyncPresent`**: submit vazio no Turnip sinalizava a fence imediatamente sem esperar a GPU; corrigido com `done_semaphores_` (`VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT`), porém SurfaceFlinger FIFO ainda bloqueia 22 ms em `queueBuffer`, então `souls_async_present` permanece OFF por padrão.
6. **Bug de permissões FUSE no Android 13 (RG Cube)**: `sed -i` via ADB alterava o dono do arquivo para `shell:ext_data_rw` (`660`), causando `EACCES` no app. Resolvido deixando o app criar seus arquivos ou sobrescrevendo in-place.
7. **Limitação conhecida — WMV intro do DS2 no Mi A3**: o vídeo pré-renderizado WMV (`draws=31`) exibe listras magenta no decoder de vídeo em Turnip T19 (pressionar `START` pula imediatamente para o jogo 3D, que renderiza 100% limpo).

---

### 7. Próximos passos recomendados para o Vinícius

1. **Testar o APK `APK/teste/DarkSoulsAndroid-0.4.0-test-ds1-ds2.apk`** nos três aparelhos (já está instalado em todos) — jogar DS1 e DS2 com fone de ouvido para validar qualidade subjetiva de áudio (0 underruns nos logs) e promover para `APK/versao-jogavel/` quando aprovado.
2. **Revisar os commits em `autonomous-work`** (raiz e `external/rexglue-sdk`) e fazer `merge` / `push` quando estiver satisfeito.
3. **DS2 em aparelhos de entrada (Mi A3 e RG Cube)**: atualmente roda `10,0–10,7 FPS` em `360p` (71 passes e 36 transfers/frame porque o motor de iluminação diferida do DS2 faz 56 resolves/frame). Uma frente futura promissora é criar um filtro fino de `dbz3_rt_direct` específico para DS2 que elimine apenas transfers redundantes sem quebrar o G-buffer de iluminação, dobrando o FPS no Mi A3 e RG Cube.
4. **DS2 vídeo WMV no Mi A3**: opcionalmente adicionar o nome do vídeo de abertura em `swordman_skip_movies` para DS2 caso queira pular a intro automaticamente em Adreno 610 (ou investigar o formato `k_Cr_Y1_Cb_Y0_REP` fallback no Turnip T19).

---

## Relatório anterior (estado em 2026-12-01 07:55, sessão interrompida a pedido do Vinícius)

- **Pausado no meio da Fase 1** (o Vinícius precisou do Mi A3). Nenhuma otimização do jogo foi aplicada ainda:
  até agora foram só medição, ferramentas de teste e diagnóstico.
- **DS1, base no Mi A3:** 23,7 FPS de média, 1% low de 9,6 e p95 de 68 ms. A meta de 30 cravados **não** foi atingida.
- **Gargalo encontrado (medido com trace):** a CPU e a GPU trabalham em série por causa do lock da fila Vulkan,
  segurado pela SDLThread enquanto o present espera a GPU (detalhes em "Diagnóstico").
- **DS2:** não iniciado. Os arquivos do DS2 **não estão no Mi A3** (ver "Pendente para o Vinícius").
- O APK instalado no Mi A3 é o v0.3.2 **com as ferramentas de teste de debug** (AutoPilot, medição de frames e
  afinidade). O comportamento do jogo é o mesmo. O APK original continua em `APK/debug/`.

## Checkpoints git

| Repositório | Tag | Branch de trabalho |
|---|---|---|
| raiz (`git init` feito nesta sessão, antes não havia repositório) | `checkpoint-before-autonomous` (40aaa52) | `autonomous-work` |
| `external/rexglue-sdk` | `checkpoint-before-autonomous` (b769fa4) | `autonomous-work` |
| `external/rexglue-sdk/thirdparty/sdl3` (tinha mudanças de AAudio sem commit) | `checkpoint-before-autonomous` (2e465e767) | `autonomous-work` |

## O que já está pronto e funcionando — NÃO MEXER
- Launcher "Fogueira" (Compose): tela dupla DS1/DS2, configurações, importador ISO/pasta, drivers, controles e editor.
- Fluxo de importação e estrutura de pastas no aparelho (`files/games/ds1`, `ds1.toml`, `logs/`).
- DS1 jogável: boot → avisos → título → LOAD GAME → in-game (Northern Undead Asylum), áudio sem underruns.
- Pipeline de build: `./gradlew assembleDebug` (incremental, ~15 s quando só muda o código do app; a `libgame_ds1.so` religa).
- SDK: 0000–0196 aplicados por `tools/apply-sdk-patches.sh`; 0197/0198 estão no working tree do SDK (só em parte
  aplicáveis como patch). A fonte da verdade é o commit `checkpoint-before-autonomous` do SDK.

## Ferramentas de teste criadas (só build de debug)
- `app/src/debug/AndroidManifest.xml`: o GameActivity pode ser aberto direto pelo adb.
- `game/AutoPilot.kt` (broadcast `com.dfdx047.darksouls.CMD`): `press BOTAO [ms]`, `axis N V MS`, `cvar k=v`,
  `pin MASCARA prefixos`, `bench-start` e `bench-stop NOME`. É registrado só com `BuildConfig.DEBUG`.
- Nativo (`android_hooks.cpp`, `game_state_jni.cpp`): grava o intervalo entre VdSwaps durante a medição (desligado,
  custa 1 load atômico por frame) e `SoulsPinThreads` (afinidade por nome de thread).
- `tools/bench.sh <serial> <nome> p1|p2|p3`: repõe o save de teste, abre o jogo, navega sozinho pelos menus
  (classifica a tela pela captura), mede N s e resume em `build/lab/bench/resumo.tsv`.
- `tools/ab.sh`: A/B ao vivo de cvars e comandos, com o jogo já aberto (`KEEP=1 bash tools/bench.sh ...`).
- `tools/bench_stats.py`: FPS médio, mínimo (janela de 1 s), 1% low, p50/p95/p99, frames >40/>50 ms, GPU ms
  (linhas `dbz3: perf`), underruns de áudio e CPU por thread.
- Trace: `build/lab/trace.cfg` (perfetto: sched + wakeups) e `build/lab/venv` com o `perfetto`+pandas para analisar
  (`build/lab/tp_q*.py`).

## Pontos de teste
- **P1 (área inicial):** fogueira do pátio do Northern Undead Asylum, parado, câmera padrão (onde o save carrega).
- **P2 (área aberta) e P3 (área pesada):** ainda não validados. O único save do aparelho está no Asylum
  (Warrior nível 4, 1h39). O `bench.sh` tem rascunhos (P2 = câmera girando 360°; P3 = subir as escadas até o salão
  do Asylum Demon), mas **não foram rodados**.

## Medições de base — DS1, Mi A3 (SD665/Adreno 610, Turnip PurpleVK 25.1, 640x360 = 50%, overlay ligado)

| Medição | FPS méd | mín (1 s) | 1% low | p50 | p95 | p99 | >50 ms | GPU ms/frame | draws/frame | underruns |
|---|---|---|---|---|---|---|---|---|---|---|
| P1 60 s (base_p1) | 23,7 | 21,7 | 9,6 | 33,7 | 67,9 | 99,7 | 400/1432 | 25,6 (máx 48) | 2306 | 0 |
| P1 30 s, vsync do guest desligado | 26,5 | 26,3 | 17,7 | 37,4 | 51,8 | 54,6 | 56/693 | 22,9 | 2015 | 0 |

- CPU (top, % de um núcleo): GPU Commands 40%, HighGraphics 32%, Main XThread 27%, XThread worker 14%.
- Os tempos de frame são múltiplos de 16,7 ms (o jogo espera o vblank emulado a 60 Hz): frames de 33, 50, 67 e 83 ms.
- Áudio: 0 underruns em todas as medições (cerca de 50 callbacks/s, fila máxima 8). Ainda não foi feito teste de
  ouvido (estalos, dessincronia, sons faltando).

## A/B já testados (P1, ao vivo, 30 s cada) — nenhum ganho
| Variante | FPS |
|---|---|
| base | 24,1 |
| `vulkan_submit_on_primary_buffer_end=true` | 23,5 |
| `vulkan_mid_frame_submission_draws=1100` | 24,0 |
| `vulkan_mid_frame_submission_draws=600` | 23,2 |
| threads quentes fixas nos núcleos grandes (cpu4-7) | 24,2 |
| todas as threads em cpu4-7 | 24,1 |

- A afinidade não ajuda: o trace mostra que as threads quentes já rodam 93–98% do tempo nos A73.

## Diagnóstico (trace perfetto em P1, `build/lab/ds1_p1_novsync.pftrace`)
1. A **GPU Commands** (o command processor) dorme cerca de 17 ms por frame esperando a **SDLThread** (110 vezes em 6 s).
2. A SDLThread, antes de acordá-la, dorme 35–50 ms esperando a GPU (`kgsl-events`) e acorda a GPU Commands
   ~0,13 ms depois. Ou seja, a SDLThread segura o **mutex da única VkQueue** enquanto espera a GPU dentro do
   present (`vkQueuePresentKHR` em `vulkan_presenter.cpp`, ou o submit do paint). Com isso, o command processor não
   consegue submeter nem seguir: **a CPU e a GPU ficam em série.**
3. A **HighGraphics** (thread de render do jogo) passa cerca de 17 ms por frame em sleeps de 1 ms (polling),
   esperando o command processor.
4. A soma bate: sem vblank o frame leva cerca de 37 ms. Os pedaços somados em paralelo dariam ~23 ms (GPU).

## Próximo passo (onde parei)
- **SDK, branch `autonomous-work`, commit WIP "0199": instrumentação NÃO compilada nem testada.** Ela mede a
  espera pelo mutex e o tempo dentro do submit do CP, do submit do refresh, do submit do paint e do
  `vkQueuePresentKHR` (`rex::perf::RecordQueueOp`). Falta:
  1. imprimir `GetQueueOpStats` na linha `dbz3: perf` (`Dbz3LogGuestPerformanceVulkan`, command_processor.cpp);
  2. compilar, instalar e medir em P1 para confirmar qual chamada segura o lock;
  3. corrigir sem segurar o lock da fila durante a espera da GPU. Opções em ordem conservadora:
     a) esperar a fence do paint fora do lock antes do present;
     b) o CP não bloquear no lock (continuar gravando e submeter depois);
     c) uma segunda VkQueue para o present, se o Turnip expuser mais de uma.
  Depois de cada uma: medir P1 (meta: p95 ≤ 34 ms, 1% low perto de 30) e comparar.
- Depois: validar P2/P3, áudio de ouvido, e as outras frentes (cache de pipelines, alocações por frame).

## Decisões tomadas
- A raiz não era um repositório git: fiz `git init` com o `.gitignore` que já existia (sem `assets/`, `external/`,
  `generated/`, `APK/`, `build/`). Os drivers de `tools/drivers/` (~40 MB) entraram no checkpoint.
- O SDK e o SDL3 ganharam branch e commit de checkpoint próprios (a branch original e o HEAD 465f9ef continuam intactos).
- Backup do save do DS1 em `build/lab/save-ds1-2026-12-01/`. Ele foi feito depois de 2 min parado na fogueira
  (o autosave só mudou o tempo de jogo). Cada medição repõe esse save, e no fim da sessão ele foi reposto no aparelho
  (md5 conferido).
- Medições com a config do Vinícius (`ds1.toml` intocado, overlay ligado) + `dbz3_perf_logging=true` (ao vivo).
- `frame_rate = "30"` no `ds1.toml` **não tem efeito**: essa cvar não existe no SDK (o launcher grava, o runtime ignora).
  Não mexi; fica registrado.
- Nenhuma otimização aplicada ainda, por isso não houve regressão a reverter.

## Pendente para o Vinícius
- **Arquivos do DS2 não estão no Mi A3** (só `games/ds1`; o Odin3 também só tem ds1, com o app v0.1.1). No PC estão
  em `assets/ds2` (5,5 GB) e o Mi A3 tem 17 GB livres. Quando for a Fase 2: copiar para `files/games/ds2` (adb push,
  ~10 min por Wi-Fi) ou pelo importador do launcher.
- Os pontos P2 (área aberta) e P3 (área pesada) dependem de avançar no jogo: o save só chega ao Asylum. Se houver
  um save mais adiante (Firelink, Undead Burg), ele dá pontos de teste melhores.
- O APK instalado tem as ferramentas de debug; para voltar ao original: `adb install -r APK/debug/DarkSoulsAndroid-v0.3.2-playable-ds1-debug.apk`.

## Estado de cada jogo
- **DS1:** jogável; cerca de 24 FPS no Mi A3 na área inicial; áudio sem underruns. O gargalo foi identificado e a
  correção não começou.
- **DS2:** build desligado (`ds.buildDs2`), `generated/ds2` existe (codegen feito), arquivos fora do aparelho;
  não iniciado.

## 2026-12-06 — DS1 PC (DFDRecomp + DXVK) QA e Benchmark no Xiaomi Mi A3 (`192.168.1.136:5555`)
- **Fixes integrados e validados no aparelho (`APK/teste/DarkSoulsAndroid-PC-test.apk`):**
  - `adrenotools` em `libds1pc.so` + `PcGameActivity.kt` (saiu da tela preta no Qualcomm `512.502.0` `BCn=NAO` usando driver Turnip customizado com `BCn=SIM`).
  - Unlock 60 FPS (`CSFlipper` bypass + `dt` dinâmico `[0.004, 1/15]` em `sub_00F91770`, menus a **60,0 FPS**), CRT x87 `0x00ACF984` (corrigiu crash ao abrir a cela no Undead Asylum), `host_ptr` lock-free em `ds1_d3d9.cpp`.
  - Sincronização bidirecional de 4 seções em `DarkSouls.ini` + fix `GetDesktopWindow` (`kHwndDesktop` retorna `>= 1920x1080`, eliminando crash em `640x360`).
  - Fix de `SIGSEGV` aleatório no boot (`0x2000000032`) causado por dump diagnóstico em `steam_RunCallbacks` (`ds1_steam.cpp`).
- **QA em gameplay (Undead Asylum):** chave coletada, cela aberta, corredor percorrido, câmera touch + analógico + `A/B/X/Y/LB/LT/RB/RT/D-pad/ST` + menu de pausa e `Quit Game` verificados visualmente. Pendente auto-troca `A·MENU` → `FULL` no modo PC.
- **Comparação de drivers no Mi A3 (`800x450`, 3D):** `Turnip v27.0.0-R3` (`libvulkan_freedreno.so`, **12,4–13,2 FPS**, ativo no aparelho) vs `Turnip 25.1.0 T19-toasted` (`vulkan.purple.so`, `11,8–12,5 FPS`), ambos com imagem limpa; Qualcomm sistema = tela preta.
- **Comparação de resoluções (`Turnip v27.0.0-R3`, 3D):** `800x450` (`12,4–13,2 FPS`), `1024x576` (`12,7–13,0 FPS`), `1280x720` (`10,9–12,1 FPS`), `640x360` (sem crash, faz fallback para `CreateDevice(1920x1080)` a `11,6–11,8 FPS` pois a tabela fixa do executável começa em `800x450`). Detalhes completos em [HANDOFF_DS1_PC.md](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/HANDOFF_DS1_PC.md).

## 2026-12-10 — DS3 dentro do Bonfire (relatório 12)
- Runtime do DS3 Recomp no APK (`jniLibs`, libc++ r29 renomeado para `libc++_bbrt.so`, Turnip Gen8 V39/v27 R3); `Ds3GameActivity` no processo `:ds3`.
- Setup pelo Bonfire: pasta do dump, importação/validação do AOT (SHA-256 + hash da imagem), `bb-prepare`, com erros que dizem o que fazer.
- Perfis por GPU (8xx 1080p60, 7xx médio, 6xx baixo, Mali baixo com camada) e todos os ajustes na aba Gráficos; cena 540p/720p/nativa. A saída é fixa em 1920x1080, a do próprio jogo.
- Toque e controle com troca MENU/COMBATE pelo HUD (patch `patches/ds3/0001`); contador de desempenho em níveis; menu lateral ao vivo pelo `ctrl-live.state`.
- Odin 3, só pelo Bonfire: título → Continue → 5+ min de jogo por toque, 60 FPS (mediana 16,74 ms); 720p a 60 FPS; nativa a ~42–45 FPS.
- Regressão: DS2 e DS1 PC abrem com o APK final.
- Lacunas: só testado no Odin 3 (7xx/6xx/Mali e camada Mali sem teste em aparelho), erros do AOT vistos só no código, rótulos de toque no estilo Xbox.
- Commits `1d844da`..`2b0b082` (+ docs). Sem push.

## 2026-12-30 — Rodada v0.6.3 (branch `dev/bonfire-0.6.3`, sem push)

### Decisões tomadas sozinho (opção mais conservadora)
- O código da Fase 1 foi escrito enquanto os jogos eram copiados para os aparelhos. A linha de base continua a ser medida
  com o APK da v0.6.2 (`build/lab/063/apk/base-062-debug.apk`) antes de instalar qualquer build novo.
- P9: executável diferente do testado só gera aviso no log; o jogo só é barrado quando não pode abrir (não é PE, tem DRM,
  outra versão).
- P10: cópia `.ultimo` a cada save e histórico de 5 com pelo menos 5 min entre elas, em `saves_copias/`, fora de `saves/`.
- D1: em "automático", o DS3 segue o driver ativo na aba Drivers. D3: perfil pela GPU, limites de memória pela RAM.
- O `bb-probe` do APK v0.6.2 era mais antigo que o patch DS3 0004; recompilado, e `package_runtime.sh` agora recusa isso.
- `tools/bench.sh` lê a tela e só reconhece menus em inglês no Mi A3. As medições desta rodada usam
  `tools/bench_game.py`, que sabe pelo estado do jogo que chegou ao mundo.

### Cruzamento dos logs das issues com a seção 9
- **#19 e #26 são o mesmo crash**: Media ID `53830F53`, SIGBUS em `RtlEnterCriticalSection`, mesma pilha e mesmos
  deslocamentos em `libgame_ds1.so`. Não depende da GPU (Adreno 740 e Mali-G77). Falta comparar a imagem descomprimida (X9).
- **#25**: 351 `VK_ERROR_INVALID_EXTERNAL_HANDLE_KHR` ao criar swapchain e 28 `VK_ERROR_SURFACE_LOST_KHR` com PanVK. É o
  sintoma do P8, mas o P8 ainda não foi validado em aparelho.
- **#22 e #23**: o `SIGSEGV` que aparece no log do DS3 é um teste interno do runtime que passou, não um crash.
- **#24**: o log mostra a limpeza de caches a cada troca de driver (R3).
- **#29** é nova e não está na tabela: sugestões de memória e calor para o DS3, com código anexo.

### RG Cube: espaço
- Livre: 2,5 GB com DS1 e DS1 PC copiados; o DS2 precisa de uns 7 GB. Slipstream, GTA, GT4 e Forza (os autorizados no
  HANDOFF) não estão mais no aparelho, então nada do usuário foi apagado.
- O DS2 é medido a partir do cartão SD, em `/storage/6A55-7C3B/bonfire-bench/ds2` (pasta minha, 6,8 GB; apagar no fim).
- Para o Vinícius decidir: há pares de mesmo tamanho em `Download` e `Download/DragonRageISOs` (BT4, 5,3 GB; BT3, 3,0 GB).
  O conteúdo não foi comparado.

### Linha de base v0.6.2 medida em 2026-12-30/31 (3 rodadas de 60 s, mesma cena e save)
| Aparelho | Jogo | FPS | 1% low | p50 / p95 / p99 (ms) | GPU (ms) |
|---|---|---|---|---|---|
| RP5 | DS1 360, 720p, driver Qualcomm | 24,7–24,8 | 14,7 | 33,4 / 65,9 / 67,6 | 39,4 |
| RP5 | DS2 360 | 30,0 | 29,8–30,0 | 33,3 / 33,3 / 33,3 | 17 |
| RP5 | DS1 PC (relógio da GPU livre) | 48,7–49,0 | — | — | — |
| RG Cube | DS1 360, 360p, driver Arm | 16,3–16,6 | 7,7 | 65 / 107 / 125 | 39,1 |
| RG Cube | DS1 PC, sem som | 36,2–36,3 | 28,0–29,2 | — | — |
| Mi A3 | DS1 360, 360p, Turnip T19 | 19,6 | 14,4 | 48 / 67,5 / 69 | 21,9 |
| Mi A3 | DS1 360, 360p, driver Qualcomm | 12,6–12,7 | 8,1 | — | 58,9 |
| Mi A3 | DS2 360, 360p, Turnip T19 (1ª rodada) | 19,9 | 14,1 | 49,8 / 63,3 / 68,1 | 31,0 |
| Mi A3 | DS2 360, 360p, driver Qualcomm | 1,4 | 1,4 | — | 710 |

- O Mi A3 estava com o driver da Qualcomm. Instalei o Turnip T19 dos relatórios. As linhas do DS1 PC medidas depois de um
  jogo 360 não valem como linha de base: o relógio da GPU ficou preso no mínimo (R8, abaixo).

### R8 (defeito novo): relógio da GPU Adreno preso depois de um jogo 360
- O "turbo" dos jogos 360 vale para o aparelho inteiro e sobrevive ao processo. Depois dele a GPU acorda no nível mínimo.
  RP5, DS1 PC: 16,7 FPS a 305 MHz com o defeito e 49,0 a 905 MHz sem ele. Mi A3, na mesma sessão: 4,5 → 10 FPS.
- No DS1 360 o turbo não rende nada no RP5: 24,7 FPS com e sem.

### R5: matriz medida (v0.6.2, 60 s por rodada, alternadas)
| Aparelho | Variante | FPS | 1% low | GPU (ms) |
|---|---|---|---|---|
| RG Cube, DS1 | (a) padrão | 16,7 / 16,5 | 8 | 39 |
| RG Cube, DS1 | (b) `souls_host_2x_as_1x` | 27,8 / 27,4 | 18,9 | 25,5 |
| RG Cube, DS1 | (c) host_2x sem unificar | 17,4 / 17,4 | 8,5 | — |
| RG Cube, DS1 | (d) unificar sem host_2x | 27,5 / 27,6 | 18,4 | 25,4 |
| RP5, DS1 | (a) padrão | 24,7 / 24,6 | 14,6 | 39,4 |
| RP5, DS1 | (b) `souls_host_2x_as_1x` | 30,0 / 30,0 | 29,4 | 18,2 |
| RP5, DS2 | (b) `souls_host_2x_as_1x` | 30,0 | 29,8 | 17,2 |

- O ganho vem da unificação das tiles, não do host_2x. Imagem: (b) contra (a) difere em 0,28% dos pixels no RG Cube (ruído
  da própria cena: 0,21–0,48%) e em 0,88% no RP5 (ruído 0,40%, chama animada).
- A variante (d) fecha a questão: unificar sem o host_2x rende o mesmo e mantém o MSAA 2x. Vira padrão no DS1 em todas as
  GPUs (`souls_unify_without_host_2x`). Falta a cena da chama ao longe.

### P1 e P2 no aparelho
- P1, RG Cube: 110 s gravados de dentro do jogo (`DS1_PC_SOM_WAV`). Cliques do menu, música, ambiente do Asilo e golpes; até
  15 vozes, 0 buracos, 0 falhas, pico de −3 dB. Volta do segundo plano certa. Faltam 30 minutos seguidos e troca de área.
- P2: autoteste da Lua passa no PC e no RG Cube (20 mil erros seguidos).

- `souls_host_2x_as_1x` só liga em Adreno fraco, então a unificação das tiles do DS1 (R5) está desligada também no RP5.
- RP5, DS1, v0.6.2: a espada aparece como silhueta cinza chapada; no RG Cube, na mesma cena, está normal. Investigar.

### P11: gerador do DS1 PC
- Defeito achado: o gerador supunha que as flags morrem em CALL e RET. `_RTC_CheckEsp` (10.889 chamadas) lia um ZF velho e
  `sqrt`/`acos` recebem resultado no ZF. Corrigido com análise entre funções (DFDRecomp `398382e`).
- `__restrict` no contexto e na memória do jogo, e flags salvas só onde alguém as lê: um bloco ARM64 passou de 2,92 para
  2,05 MB. Falta medir o ganho nos aparelhos.
- Prova no PC (`tests/gen_state_dump.cpp`): 51.448 execuções completas iguais nas duas versões; só a função do relógio varia.
- A primeira versão, sem a análise, divergia em 4.626 entradas. Nunca trocar o gerador sem rodar essa comparação.

### P12 (novo): DS1 PC, quadros desenhados que não chegam à tela
- O modo de apresentação era MAILBOX: com a GPU no limite, cada quadro novo substitui o anterior, que ainda esperava na fila.
- Mi A3, rodadas alternadas de 60 s: MAILBOX 5,9 e 5,9 FPS na tela (11,9 desenhados); FIFO 11,7 e 11,7 (11,7 desenhados).
  RP5 com MAILBOX: 49 desenhados, 38 na tela. RG Cube não perde quadros (35,8 e 35,8).
- Agora FIFO sempre que o limite de FPS cabe nos hertz da tela (`7c2610d`).
- Os jogos do Xbox 360 no RG Cube e no RP5 mostram tudo o que desenham; lá nada muda.

### R5 no DS2
- RG Cube, DS2, 60 s: padrão 20,0 e 20,4 FPS; com `souls_host_2x_as_1x` 20,2 e 20,4. Empate: não ligar no DS2.

### Faixa escura do RP5 (DS1 360, só a 100% de resolução)
- O miolo correto tem 960×704 de uma imagem de 1024×720. O jogo limpa uma camada de 512×360 (EDRAM 1722, pitch 7) em duas
  partes: os blocos inteiros (480×352) como profundidade e as sobras como cor. Com `dbz3_rt_direct` cada parte cai numa
  imagem. A cópia das sobras (C@1722 → D@1722) só era mantida abaixo de 100%.
- `dbz3_rt_keep_cd=true` não serve: traz também as cópias da base 0, que apagam o miolo.
- Correção em teste: `souls_keep_clear_strips` (ligada por padrão) mantém só a cópia de mesma base (≠ 0) e mesmo pitch.

### D2, D5 e D6
- D2 (`ef0691a`): testada no Poco com queda simulada, só com shaders de computação. Falta o custo no jogo (RG Cube).
- D5: o motor não troca a resolução da cena sem reiniciar. Os degraus de calor baixam o limite de FPS ao vivo
  (`BONFIRE_FPS_CAP`, `patches/ds3/0005`) e, no estado crítico, sombra, luz, reflexo e efeitos. 40 FPS só aparece onde a tela
  comporta. A memória livre de cada carregamento vai para o `app.log`. Falta testar no aparelho.
- D6 (`8891f02`): pacote de atualização recusado antes de extrair.

### P13 (novo): DS1 360 mostra o dobro das imagens que desenha
- O FPS que medíamos conta trocas de tela. Todo quadro de verdade tem ~4.000 draws, em qualquer aparelho; abaixo de ~30 FPS
  a média cai à metade, porque uma troca em cada duas repete a imagem anterior.
- Imagens novas por segundo, recalculadas dos logs: v0.6.2 no RP5 17,9 (24,7 trocas), RG Cube 8,3 (16,5), Mi A3 com T19 9,8
  (19,6). Com o R5: RP5 30,0 e RG Cube 16,7. **As tabelas antigas do DS1 360 abaixo de 30 FPS têm este erro.** DS2 não tem.
- Causa: pulo de quadro do próprio jogo. `sub_82F94F00` mede a troca e devolve 2 se atrasou; `sub_82288140` guarda isso e o
  passo seguinte roda sem desenhar a cena. A troca desse passo mistura os dois últimos quadros e ainda espera o prazo.
- `souls_ds1_frame_skip=false` desenha todos, mas cada passo avança um tempo fixo e o jogo desacelera. Três rodadas alternadas
  de 60 s, sem variação: Mi A3 9,8 → 14,6 imagens/s, com 19,6 → 14,6 passos/s; RG Cube 16,7 → 21,5 e 27,7 → 21,5. O normal
  são 30 passos/s. **Decisão: fica ligado, como no console.** O ganho vem da apresentação em thread própria.
- Duas hipóteses caíram na medição do Mi A3 (9,8 imagens/s com e sem cada chave): a reapresentação de `sub_827E52A0` e o byte
  69, que não é uma opção do jogo, e sim o histórico do byte 53.
- O log e a bancada ganham `imagens_novas`. A resolução dinâmica usava a média do tempo de GPU com as trocas vazias dentro
  e via metade da carga; corrigido junto.

### X8 / issue #24
- O log do usuário mostra a resolução dinâmica ligada (50 a 75%, mais de 100 trocas de escala). Não é defeito só da GPU.
- Reproduzido no Mi A3 e no RP5: em qualquer escala abaixo de 100% a imagem acaba 16 linhas do jogo antes do fim (linha 388
  de 396 a 55%). A faixa azul do usuário fica no mesmo lugar (linha 1058 de 1080).
- Causa: o jogo limpa uma camada de 512×360 em duas partes (480×352 e as sobras). A cópia que as junta parava em 55% de 352
  linhas e cortava as sobras. Corrigido: até um bloco de 32 linhas a mais. RP5 a 50% e 55%: imagem inteira.

### X8: faixa escura do DS1 a 100% (GPUs que não reduzem a resolução)
- As mesmas sobras da limpeza em duas partes eram descartadas com alvos diretos: fora de 960×704 a imagem ficava escura.
- Levar as sobras deixava o miolo preto no RP5, mas não no PC. A causa era outra: sem `VK_KHR_dynamic_rendering` (o RP5 usa o
  driver da Qualcomm, Vulkan 1.1) o renderizador não anotava a área reduzida do passe, e o draw seguinte se perdia fora dela.
  Afeta qualquer driver sem essa extensão. Corrigido; no PC os dois caminhos dão a mesma imagem, pixel a pixel.
- RP5: faixa 11,6 -> 42,7 de brilho, miolo igual, 30,0 FPS, 18,2 ms de GPU (custo em rodadas alternadas ainda rodando).

### Em medição: apresentar em thread própria
- No Mi A3 e no RG Cube o `vkQueuePresentKHR` prende a thread ~33 ms por quadro (RP5: 0,2 a 0,4 ms). `souls_async_present` foi
  descartada na v0.4 por FPS de trocas, métrica errada no DS1. Repetindo com imagens novas, cruzada com o pulo de quadro.
- Primeira rodada sem o pulo: Mi A3 14,6 imagens/s (9,8 com ele), RG Cube 21,6 (16,7). Os passos do jogo caem junto (Mi A3 19,6 ->
  14,6), ou seja, mais imagens com o jogo mais lento. Nada decidido até as três rodadas.

### R4: o perfil conservador podia entrar em ciclo
- No Mi A3, com `dbz3_rt_direct` desligado o Turnip T19 perde a GPU no primeiro quadro do mundo. O perfil conservador o
  desligava, perdia a GPU de novo e deixava outro marcador. Agora a sessão conservadora não cria marcador que a repita, e as
  Adreno abaixo da 640 mantêm o alvo direto. O marcador real, no Mi A3, trouxe passe, shaders e posição do anel como previsto.

### P11, resultado final
- FIFO, três rodadas alternadas, tempo de CPU por quadro: Mi A3 48,2 → 42,0 ms, RP5 16,1 → 13,1 ms, RG Cube 20,8 → 15,8 ms.
- FPS igual nos três (a GPU limita), fora da variação só no RP5: 48,0 → 48,7, que conta como empate.

### Cuidados de bancada
- RG Cube: a DLC do DS2 é extraída para o armazenamento interno (1,1 GB) e a instalação do APK passa a falhar **sem avisar na
  tabela**. Apagar `ds2/0000000000000000/465307E4/00000002` depois de medir o DS2, conferindo que o original está no cartão.
- Poco X6 Pro: em 2026-12-31 estava em uso (tela ligada, gerenciador de arquivos) e sem o Bonfire. Não usar sem combinar.
