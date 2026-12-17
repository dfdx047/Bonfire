# Auditoria Zero-Trust & Validação Final — Bonfire v0.6.1 (`dev/bonfire-0.5`)

**Data:** 2026-12-17  
**Branch:** `dev/bonfire-0.5` (base anterior: `00f9bbc`)  
**APK final assinado:** [`APK/versao-jogavel/Bonfire-v0.6.1.apk`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/APK/versao-jogavel/Bonfire-v0.6.1.apk)  
- **Tamanho:** `123 MB`  
- **SHA-256 do APK:** `8b7c3cd75f4579381e2dff247f8ebbf52c71286d67a3b69da7e1d3f408e0c7f3`  
- **Assinatura (SHA-256):** `1a7325cfc351e27b9edf2882ace9ae2f1891989834de506e545c1f1a3fa9f532`  
- **`versionCode` / `versionName`:** `15` / `"0.6.1"`  
  > **Nota de transparência:** o `HEAD` pré-auditoria (`00f9bbc`) já havia avançado `versionCode = 15 / 0.6.1` e estava instalado como build Release (não-debuggable) nos 4 aparelhos online. Como o Android rejeita downgrade (`14` sobre `15`) via `adb install -r` e desinstalar apagaria `/sdcard/Android/data/com.dfdx047.bonfire/` (jogos e saves), mantivemos `versionCode = 15 (0.6.1)` para preservar 100% dos dados com `adb install -r`.
- **Camada Vulkan Mali (`libVkLayer_bonfire_mali.so`):** `b9427e6c1b9a8e2d87acd4b2b270c21358c2ac660c4feed2cd70b59f6aef7259`  
- **Paridade de strings:** `481 / 481 / 481` (`values` / `values-en` / `values-es`)  
- **Testes unitários:** `./gradlew :stationz-cloud:test :app:testDebugUnitTest -Pds.uiOnly=true` → **PASSOU 100%** (`ImportValidationTest`, `StationZCloudBridgeTest`, `TomlLiteTest`).

---

## 1. Erros & Pendências Encontrados na Auditoria Fria e Corrigidos

| Commit | Escopo | Problemas encontrados (causa raiz) | Correção aplicada |
|---|---|---|---|
| `1c0f2cd` | **DS1 PC** | `u32_PostQuitMessage` era stub no-op; `PcGameActivity` não tinha integração completa do `GameOverlay` (`SELECT+START`, bloqueio do controle com menu aberto, deadzone, `onResume`/`onPause`), sobrescrevia `dxvkAndroidSetRenderSize` em `surfaceChanged()`, não encerrava `:game` em `onDestroy()` (tela preta em relançamento rápido) e exibia aba de gráficos Xbox no menu lateral; `Quit Game` não existia (`Voltar à Fogueira` disparava aviso *"não saiu usando Sair do jogo"*). | Enfileirado `WM_QUIT (0x0012)` em `pc/runtime/ds1_win32.cpp`; integração completa de `GameOverlay` + `quitToBonfire()` automatizado + `Process.killProcess()` em `PcGameActivity.kt`; nova aba dedicada **Gráficos (PC)** e toggle de debug PC em `InGameSideMenu.kt`; seção de orientação PC em `PerformanceScreen.kt`; `DriverRepository.killGameProcess()` antes de abrir jogos não-PS4 em `LauncherApp.kt`. |
| `5d31bf7` | **Saves & Importação** | `SaveManager` apontava para `user_data/<id>` em vez dos caminhos reais (`<appDir>/ds1`, `<appDir>/ds2`, `<pcGameRoot>/saves`, `<appDir>/user_data/ds3`) e não excluía `00000002` (DLC 1,1 GB do DS2) nem `dlc`/`cache`/`achievements`; `clearFiles(DS1_PC)` e `importPcZip()` apagavam `saves/` do DS1 PC; `importPcZip`/`importPtbrPackZip` não validavam cabeçalho ZIP (`PK`); `importDs2Dlc()` não validava cabeçalho STFS (`CON`/`PIRS`/`LIVE`) nem Title ID `0x465307E4`; `souls_app.h` não checava `<appDir>/ds2/dlc`; `checkXexTitle()` não filtrava `isPs4`. | Corrigido `SaveManager.saveRoot()` + `EXCLUDED_DIRS`; preservado `saves/` em `clearFiles(DS1_PC)` e `importPcZip()`; adicionados `isZipHeader()` e `inspectStfsTitleId()` em `ImportValidator.kt` (verificado byte a byte no arquivo STFS real no Odin 3: `PIRS` em `0x0`, `46 53 07 e4` em `0x360`); adicionado `check_dir(appDir/ds2/dlc)` em `src/souls_app.h`; cobertura em `ImportValidationTest.kt`. |
| `6f83b4f` | **DS3, UI & Release** | `Ds3Runtime` não verificava `sce_module/`, não detectava DLC1 (`Ashes of Ariandel`) nem DLC2 (`The Ringed City`), não marcava `PARTIAL`/`versionMismatch` quando AOT divergia; `Ds3Config` não listava `17 = Português (BR)` (dumps `CUSA03388`); Home em retrato estreito (Poco X6 Pro) cortava `SAIR` para `S`; capa esquerda exibia `Port do Xbox 360` mesmo com `DS1_PC` selecionado; `GamesScreen` não tinha chip `DS3`; `GameActivity.java` exportava `DBZ3_COLLECT_UNREGISTERED=1` em Release. | Detecção de `sce_module/`, DLC1/DLC2 e `versionMismatch` em `Ds3Runtime.kt`/`Ds3Screens.kt`; `17 -> Português (BR)` em `Ds3Config.kt`; barra inferior responsiva (`narrow = maxWidth < 480.dp`) e subtítulo dinâmico `Port de PC (DXVK)` em `BonfireScreen.kt`; chip `DS3` em `GamesScreen.kt`; `DBZ3_COLLECT_UNREGISTERED` restrito a `BuildConfig.DEBUG` e strings do teclado localizadas em `GameActivity.java`; `__pycache__/` no `.gitignore`. |
| `68b22df` | **Station-Z Cloud Kit** | Solicitação do usuário: auditar `StationZ-Kit-Nuvem-2026-12-07.zip` e integrar conforme documentação caso 100% seguro. | **Auditado como 100% seguro** (código-fonte + bytecode `.aar`). Integrado via módulo-fonte `:stationz-cloud` (sem `.aar` binário opaco), `AndroidManifest.xml` (Caso 2: `SAVE_DIR=external:`, `SAVE_PATHS` dos 4 jogos, `SAVE_EXCLUDE` excluindo caches e a DLC de 1,1 GB do DS2, `ACHIEVEMENTS_DIR=files:stationz/conquistas.json`), `StationZCloudBridge.kt` (exportação atômica de conquistas + ícones + merge sem perda de conquistas no restore), `StationCloudGate` no `LauncherActivity` e rodapé condicional em `AchievementToast.kt`. |
| `d7a3922` | **PR #20 (Media ID)** | PR #20 adicionava exibição de `Media ID`, SHA-1 completo e `AppLog.w` sobre `main` (`v0.4.5`), enquanto `00f9bbc` já tinha `versionMismatch` + diálogo em `dev/bonfire-0.5`. | Incorporadas as melhorias complementares do PR #20 com `Co-authored-by: Guilherme Augusto Paim`: `supportedMediaIdHex`, `xexMediaId`, comparação SHA-1 completo (40 chars), `AppLog.w` em `importIso`/`importFolder`, linha `Media ID:` em `GamesScreen.kt` e nota de sincronia em `tools/versions.env`. |
| `69d3bc7` | **Issue #8 (Drivers & TOML)** | Relato cirúrgico de `@pedrimhp777-oss`: (1) voltar para "Driver do sistema" deixava driver alternativo residual no `:game` enquanto a UI dizia "padrão"; (2) chaves duplicadas em `ds1.toml` (`gpu_plugin = "xenos"`) sobreviviam ao `mergeWrite()` e faziam o `toml++` falhar silenciosamente. | `DriverRepository.useSystem()` agora limpa `activeDriverDir` + `internalDir/driver` + `.so` residuais e `activeDriverName()` faz fallback para `activeDriverInfo()?.name`; `TomlLite.mergeWrite()` deduplica chaves por escopo e insere chaves raiz antes de `[seções]` (coberto por `TomlLiteTest.kt`). |

---

## 2. Auditoria de Segurança: `StationZ-Kit-Nuvem-2026-12-07.zip`

- **SHA-256 do ZIP:** `8eecc4a065c6ca2879dfd58fceaf1e2290aa200956a38bb016b3cca27f6fc3a1`
- **Veredito:** **APROVADO / 100% SEGURO.**
- **Evidências verificadas:**
  - Todas as 7 classes Java (`StationCloud`, `StationCloudInit`, `StationCloudGate`, `SaveFolders`, `CloudChoiceDialog`, `AchievementIcons`, `StationOnline`) + `AndroidManifest.xml` auditadas linha a linha e comparadas com o bytecode de `stationz-cloud-release.aar` via `javap`.
  - **Zero permissões extras** declaradas; zero telemetria, zero código nativo, zero reflexão/classloading dinâmico.
  - **Certificate pinning estrito:** `StationCloud.trusted()` exige que `com.stationz.cloudsaves` / `com.stationz.testeoff.cloudsaves` pertençam aos pacotes oficiais e batam SHA-256 em `TRUSTED_CERTS`, rejeitando múltiplos signers.
  - **Proteção de integridade:** `SaveFolders.restoreFrom()` bloqueia zip-slip (`safeEntryName()` + dupla checagem de `getCanonicalPath()`), limita zip a 50 MB compactado / 512 MB descomprimido e mantém 3 backups locais (`antes-da-nuvem-*.zip`) antes de substituir qualquer save.
  - **No-op silencioso:** validado em RP5, Poco X6 Pro e Mi A3 sem o app Station-Z instalado — `StationCloudGate` retorna imediatamente sem atraso nem erro.
  - **Caminho de integração escolhido:** módulo-fonte `:stationz-cloud` (Jeito B do `guia/02-colocar-a-biblioteca.md`), sem binário `.aar` opaco no repositório, com regra `-keep class br.com.stationz.cloud.** { *; }` em `app/proguard-rules.pro`.
  - **Dados para cadastro no Station-Z (passo 06):** pacote `com.dfdx047.bonfire`, SHA-256 da release `1a7325cfc351e27b9edf2882ace9ae2f1891989834de506e545c1f1a3fa9f532`.

---

## 3. Matriz de Validação Real em Hardware (`Bonfire-v0.6.1.apk`)

Todos os screenshots foram inspecionados visualmente (em `build/lab/audit-2026-12-17/post/`).

| Aparelho | GPU / Driver | DS1 PC (DXVK) | DS3 (PS4) | DS2 Xbox | DS1 Xbox | Notas / Higiene |
|---|---|---|---|---|---|---|
| **Retroid Pocket 5** (`192.168.1.89`) | Adreno 650 / Turnip v27 R4 | **VALIDADO 3D (`Profundezas`)** — 45,5–51,5 FPS, PT-BR embutido, `A·COMB`, novo menu **Gráficos PC**, `Voltar à Fogueira` (`quitToBonfire`) salvou (`60:47:15 → 60:48:29`) e encerrou `:game` com **0 órfãos**; relançamento imediato sem tela preta e **sem aviso de saída incorreta**; `StationCloudGate` transparente. | Dump instalado; APK atualizado via `install -r` | Instalado + DLC | Instalado | 56/56 saves MD5 **OK**; 0 órfãos |
| **Poco X6 Pro** (`192.168.1.212`) | Mali-G615 MC6 / `ArmProprietary` | Instalado | **VALIDADO 3D (`Cemetery of Ash`)** — **20–21 FPS** (`49,3 ms`), `libVkLayer_bonfire_mali.so`, controles PS4 + `A·COMB`, 0 processos ativos após parada | **VALIDADO (`Scholar of the First Sin` Ver 1.10 / Cal 1.13)** — **29–30 FPS**, DLC montada (`XamContentCreate -> 0`), **0 underruns**, preset Mali | **VALIDADO** — **30 FPS**, PT-BR embutido, **0 underruns**, `StationCloudGate` transparente | Home retrato corrigida (`INICIAR / CONFIGURAÇÕES / SAIR` sem corte); bateria final **31,9 °C**; 76/76 saves MD5 **OK**; 0 órfãos |
| **Xiaomi Mi A3** (`192.168.1.136`) | Adreno 610 / Turnip v27 R3 | **VALIDADO 3D (`Profundezas`)** — `DXVK 1.9.2b` auto, `800×450 @ 30 FPS`, PT-BR embutido, `A·COMB`, imagem limpa, `StationCloudGate` transparente | Dump presente | **VALIDADO** — **30 FPS** (`640×360 → 720p`), Turnip 1.3.368, DLC montada, **0 underruns** | Instalado | Home capa `Port de PC (DXVK)` validada; 39/39 saves MD5 **OK**; 0 órfãos |
| **AYN Odin 3** (`192.168.1.247`) | Adreno 830 / Turnip T30 | Instalado | Dump `CUSA07439` + DLC1/DLC2 verificados | **VALIDADO 3D (`Altar Encantado`)** — PT-BR, DLC Compatibility Pack 4 montada, **0 underruns**, 6–11 vozes XMA | Instalado | **`fan_mode=4`** e `stayon=2` preservados; APK `Bonfire-v0.6.1.apk` instalado via `install -r`; aparelho entrou em bloqueio seguro (`secure=true`) por timeout após instalação (respeitado sem tentativa de bypass); 66/66 saves MD5 **OK**; 0 órfãos |
| **Anbernic RG Cube** (`192.168.1.184`) | Mali-G57 | **OFFLINE** (`No route to host`) | **OFFLINE** | **OFFLINE** | **OFFLINE** | Sem rota na rede durante a sessão |

> **Aparelhos intocados:** Odin 2 Mini (`192.168.1.68`) e Honor `PTP-N49` não receberam nenhum comando ADB.  
> **Integridade total de saves:** **237 / 237** arquivos conferidos contra `build/lab/saves-2026-12-17-backup/MD5SUMS.txt` (**100% MD5 MATCH**, 0 divergências).

---

## 4. Auditoria do PR #20 e Respostas às Issues do GitHub

- **PR #20 (`sminato27`, `fix/xex-revision-check`):** 100% limpo e legítimo, sem nada suspeito. Não fizemos merge direto na `main` porque `main` está em `v0.4.5` e a `dev/bonfire-0.5` já possui `versionMismatch` + diálogo de confirmação; incorporamos as melhorias complementares (Media ID nos metadados, SHA-1 completo, `AppLog.w` na importação, nota em `versions.env`) em `d7a3922` com `Co-authored-by` e deixamos comentário agradecendo e explicando no PR #20.
- **Issues respondidas com dados validados:**
  - `#5`, `#8`, `#11`, `#13`, `#14`, `#15`, `#16`, `#17`, `#18`, `#19` (issues `#10` e `#12` já tinham resposta completa aguardando logs do usuário — não duplicamos). Nenhuma issue aberta foi fechada prematuramente.

---

## 5. Limitações Conhecidas e Próximos Passos

1. **Áudio do DS1 PC:** `pc/runtime/ds1_fmod.cpp` ainda é stub HLE (`fmod_ok`), portanto DS1 PC segue sem áudio até implementação do backend FMOD.
2. **Anbernic RG Cube offline:** precisa de validação do `Bonfire-v0.6.1.apk` quando voltar à rede.
3. **Odin 3 pós-instalação:** validar visualmente o pós-install de DS3 / DS1 PC com Turnip T30 quando a tela estiver desbloqueada.
4. **Issue #18 (`recompsoftware.com`):** substituir `art_ds1.jpg`, `art_ds2.jpg` e `art_ds3.jpg` por artes originais sem material protegido por direitos autorais.
5. **Issue #8 (tamanho de log):** reduzir frequência da linha de telemetria de áudio (`~2,5 MB/min`) em builds Release.
6. **GitHub:** nenhum `git push` nem `gh release` foi executado — todos os commits estão locais em `dev/bonfire-0.5` prontos para revisão e publicação pelo mantenedor.
