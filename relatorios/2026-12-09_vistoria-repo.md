# Vistoria do repositório — Bonfire / DarkSoulsAndroid

**Data:** 2026-12-09  
**Branch:** `main` (`4e33f19`, igual a `origin/main` → https://github.com/dfdx047/Bonfire)  
**Versão no Gradle:** `0.4.5` (`versionCode 12`), pacote `com.dfdx047.bonfire`, minSdk 30, target 35, NDK 28.2

---

## 1. Resumo

| Frente | Estado |
|---|---|
| **Bonfire (Xbox 360, DS1 + DS2)** | Publicado na `v0.4.5` (commit `f5794e3`) + auto-updater (`4e33f19`). Tudo commitado e enviado ao GitHub. Estável nos 3 aparelhos (Mi A3, RG Cube, Odin 3) e no Poco X6 Pro. |
| **Port DS1 PC (DFDRecomp + DXVK)** | **Funciona no aparelho** (boot → Undead Asylum 3D jogável no Mi A3 e no RG Cube), mas **nada foi commitado**: são 16 arquivos alterados, uma Activity nova e a pasta `pc/` inteira sem git. Desempenho no Mi A3: **~13 FPS**, limitado pela CPU. |
| **Compilação do launcher** | `./gradlew :app:compileDebugKotlin -Pds.uiOnly=true` passou **sem erros** com as alterações locais (rodado agora). O build nativo completo não foi rodado nesta vistoria. |
| **Testes automatizados** | Não existem (`app/src/test` e `androidTest` não existem). A validação é feita à mão no aparelho e com `tools/bench.sh`. |

---

## 2. Git

### 2.1 Repositório raiz
- `main` == `origin/main` (último commit em 2026-12-04 22:59 UTC). 18 commits no total.
- A branch `autonomous-work` não tem nenhum commit fora da `main` (já foi integrada) → pode ser apagada.
- Não há stash.

**Alterações não commitadas (+452 / −27 linhas):**

| Arquivo | O que mudou |
|---|---|
| `AndroidManifest.xml` | Nova `PcGameActivity` (processo `:game`, **`exported="true"`**) |
| `data/SoulsGame.kt` | Novo `DS1_PC` (`isPc`, Steam AppID 211420, `libds1pc`) |
| `data/AppPaths.kt` | `pcExeFile()`, `pcIniFile()` |
| `data/GameConfig.kt` | 10 chaves `pc_*` + sincronização nos dois sentidos com `DarkSouls.ini` (`mergeFromPcIni` / `writePcIni`) |
| `data/GameFiles.kt` | `inspectPc()`, `importPcZip()`, import de pasta aceitando `DARKSOULS.exe` |
| `ui/LauncherViewModel.kt` | `ds1PcConfig`, `reloadPcConfig()`, `importPcZip()` |
| `ui/LauncherApp.kt`, `GamesScreen.kt`, `BonfireScreen.kt`, `PerformanceScreen.kt` | Chip "DS1 PC", botões de import PC, tela de gráficos PC |
| `game/GameOverlay.kt` | Desliga a troca automática `A·MENU`↔`FULL` no modo PC |
| `org/libsdl/app/SoulsPad.java` | `PcSink` (manda o controle para a JNI do PC) |
| `LogExporter.kt`, `LauncherActivity.kt` | Logs/TOML do DS1 PC, recarrega a config ao voltar |
| `.gitignore` | ignora `pc_source/`, `pc/generated/`, `pc/build/` |
| `PROGRESS.md` | Seções de 2026-12-05 e 2026-12-06 sobre o port PC |

**Arquivos fora do git:**
- `HANDOFF_DS1_PC.md` — documento principal do port PC.
- `app/src/main/java/.../game/PcGameActivity.kt` (391 linhas).
- `pc/` → `CMakeLists.txt`, `ds1_pc.toml` (1,1 MB), `runtime/` (8 arquivos, ~4.500 linhas), `tools/rgcube_iter.sh`.
- `app/src/main/jniLibs/arm64-v8a/` → `libds1pc.so` (**97 MB**) + `libdxvk_android.so` (3,1 MB). São binários e **não deveriam ir para o git**.

### 2.2 Repositórios externos
| Repo | Branch / commit | Estado |
|---|---|---|
| `external/rexglue-sdk` | `autonomous-work` @ `9b1dc2f` (0.4.3) | 10 arquivos alterados (+480/−123). É o **patch `0209` (v0.4.5)** aplicado no working tree (conferido com `git apply --check -R`), mas ele **não está commitado no SDK nem registrado em `.swordman-patches`**. |
| `external/rexglue-sdk/thirdparty/sdl3` | `2e465e7` (checkpoint) | limpo |
| `external/adrenotools` | `8fae8ce` | limpo |
| `external/build-host`, `external/zerofg` | não são repositórios git | — |
| `../DFDRecomp` (outro projeto) | `c47c752` (2026-11-27) | **9 arquivos alterados sem commit** (`codegen.cpp`, `runtime/*`). O port PC depende dessas alterações. |

---

## 3. Port DS1 PC — o que está pronto e o que falta

**Pronto e testado no aparelho** (detalhes em `HANDOFF_DS1_PC.md`):
- Chega ao Undead Asylum 3D; a chave e a porta da cela funcionam; todos os botões e a câmera por toque foram verificados.
- Unlock de 60 FPS com `dt` dinâmico (menus a 60,0 FPS); crash x87 `0x00ACF984` corrigido; crash aleatório no boot `steam_RunCallbacks` corrigido.
- `adrenotools` + Turnip no Mi A3 (o driver Qualcomm do sistema mostra tela preta porque não tem BCn).
- `DarkSouls.ini` sincronizado com o launcher nos dois sentidos.

**Medições no Mi A3 (Turnip v27 R3, Undead Asylum 3D):** 800x450 → 12,4–13,2 FPS · 1024x576 → 12,7–13,0 · 1280x720 → 10,9–12,1.  
O gargalo é a CPU (`cpu(work)` 55–61 ms, ~500 draws/frame no D3D9→DXVK + laço principal single-thread). A versão 360 roda a ~27 FPS no mesmo aparelho.

**Ainda falta** (segundo o handoff):
1. Benchmark no RG Cube com o APK atual.
2. Reduzir o custo de CPU por draw (D3D9→DXVK e dispatch do DFDRecomp).
3. UX: botão de teclado (IME) no menu in-game; a troca automática de layout no modo PC está desligada.
4. Remover os logs de diagnóstico: hoje há **29 marcações `[DS1-…]`** em `pc/runtime/*.cpp`.
5. Release em `APK/versao-jogavel/`.

---

## 4. Problemas encontrados (por prioridade)

### Alta
1. **Trabalho do port PC só existe no disco.** `pc/runtime`, `PcGameActivity.kt`, o handoff e as alterações no DFDRecomp e no SDK (0209) não estão em nenhum commit. Se o disco falhar ou alguém rodar um `git checkout .`, tudo se perde.
2. **`jniLibs/` não está no `.gitignore` e entra em todo APK.** O Gradle empacota `app/src/main/jniLibs` automaticamente, então qualquer build (inclusive a release 0.4.x com auto-updater) passa a levar +100 MB de `libds1pc.so`. O APK de teste PC tem 203 MB, contra 71 MB da v0.4.5. Um `git add .` também mandaria os binários para o GitHub.
3. **Caminhos absolutos para fora do projeto:**
   - `pc/CMakeLists.txt:7-8` → `/home/dfdx047/.../DFDRecomp` e `/home/dfdx047/.../ProjectSwordMan/PC Version/build/lab/...` (os headers do DXVK vêm do build/lab de **outro projeto**).
   - `pc/runtime/ds1_d3d9.cpp:165` → `libdxvk_d3d9.so` de dentro do ProjectSwordMan (caminho do host Linux).
   - `pc/runtime/ds1_main.cpp:29-30` → `pc_source` fixo no código (host de teste).
   
   O build não pode ser reproduzido em outra máquina, e apagar o build/lab do ProjectSwordMan quebra o build do DS1 PC.
4. **O patch `0209` do SDK está aplicado mas não registrado no `.swordman-patches`.** Rodar `tools/apply-sdk-patches.sh` de novo tenta aplicá-lo outra vez e falha. Também não há commit no SDK que corresponda à v0.4.5 publicada.

### Média
5. **Pastas criadas por um bug de caminho:** `home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/pc_source/tmp/cache.bin` existe **na raiz do repo** e também dentro de `pc_source/`. Ambos têm 0 bytes e foram gerados em 2026-12-05 pelo build host (`ds1_win32.cpp:603-608`, `g_game_root_dir + "/tmp/"`, montando um caminho absoluto como se fosse relativo). A `home/` da raiz **não está no `.gitignore`**.
6. **`writePcIni` regrava o `DarkSouls.ini` inteiro** só com as 4 seções que o launcher conhece. Qualquer outra chave que o jogo grave é apagada a cada vez que o usuário salva no launcher. Além disso, `RefreshRate` do INI vira `pcFpsCap`, juntando duas coisas diferentes.
7. **O botão Jogar para `DS1_PC` está sempre liberado** (`LauncherApp.kt`: `SoulsGame.DS1_PC -> true`). Em builds sem `libds1pc.so`, o `UnsatisfiedLinkError` é só registrado em log (`PcGameActivity.kt:316`) e o usuário fica com a tela preta, sem nenhuma mensagem.
8. **`PcGameActivity` tem `exported="true"`**, enquanto a `GameActivity` (360) tem `exported="false"`. Outros apps conseguem abri-la; o certo é `false`.
9. **i18n:** os textos novos estão escritos direto no código em PT ("Importar pasta PC (DATA)", "Importar .ZIP", mensagens do `importPcZip`). Isso quebra a paridade PT/EN/ES 272/272/272 que foi auditada na 0.4.x.
10. **`DS1_PC` herda coisas feitas para a versão Xbox:** o mesmo título "Dark Souls" (`titleRes`), conquistas (`Achievements.load`) e pacote PT-BR (`inspectPtbrPack`), que não se aplicam à versão PC. Além disso, `inspectPc()` calcula o SHA-1 do `.exe` (17 MB) a cada `refreshInstalls()`.

### Baixa
11. O `HANDOFF` usa o `llvm-strip` do NDK **26.1**, mas o app compila com NDK **28.2**.
12. `PROGRESS.md` tem 38 KB, as seções estão fora de ordem cronológica e há trechos já superados (ex.: "DS2 não iniciado"). Não existe `TASKS.md`.
13. Sem testes unitários. Partes como `TomlLite`, `GameConfig.load/toToml`, `mergeFromPcIni` e `importPcZip` (proteção contra zip-slip) são fáceis de testar.

---

## 5. Uso de disco (~35 GB no projeto)

| Pasta | Tamanho | Observação |
|---|---:|---|
| `assets/` | 9,3 GB | arquivos dos jogos 360 (ignorado) |
| `app/` | 6,1 GB | quase tudo é `app/build` e `.cxx` |
| `build/lab/` | 5,5 GB | `ptbr_ds1` 3,7 GB, `poco_staging` 1,2 GB, `venv` 169 MB |
| `APK/` | 5,0 GB | **43 APKs**. Os de 0.1.x–0.3.x estão **duplicados** em `debug/` e `teste/` |
| `pc/build/` | 4,7 GB | `android-arm64` 4,2 GB |
| `pc_source/` | 3,3 GB | jogo PC original (ignorado) |
| `external/` | 2,1 GB | SDK |
| `generated/` + `pc/generated/` | 1,2 GB | código gerado pelo recompilador |
| `logs/` | 634 MB | 431 arquivos |

**Dá para limpar com segurança** (nada foi apagado nesta vistoria):
- APKs de teste e debug das versões 0.1.x a 0.4.3 (~3,5 GB). As jogáveis ficam em `APK/versao-jogavel/`.
- `build/lab/poco_staging`, `build/lab/ptbr_ds1`, se a validação do PT-BR já terminou (~4,9 GB).
- As duas pastas `home/` do bug de caminho (item 5).
- `pc/build/linux` (403 MB), se o build host não for mais usado.

---

## 6. Próximos passos recomendados

1. **Proteger o trabalho PC:** criar a branch `feat/ds1-pc`, commitar `pc/` (sem `generated/` e `build/`), `PcGameActivity.kt`, o handoff e as alterações do launcher. Colocar `app/src/main/jniLibs/` e `/home/` no `.gitignore`. No DFDRecomp, commitar as 9 alterações.
2. **SDK:** acrescentar `0209-…patch` ao `.swordman-patches` e commitar no `autonomous-work` do SDK (ou registrar o motivo de não commitar).
3. **Build reproduzível:** trocar os caminhos absolutos de `pc/CMakeLists.txt` por variáveis (`-DDFDRECOMP_ROOT=…`, `-DDXVK_NATIVE_INC=…`) e trazer os headers do DXVK para dentro de `external/`. Tirar `libds1pc.so` de `jniLibs` e gerar a lib por uma flag Gradle (`-Pds.buildDs1Pc=true`), como já é feito com o DS2.
4. **Correções rápidas no launcher:** `exported="false"`, liberar o Jogar só com `BuildConfig.HAS_DS1_PC`, levar os textos para `strings.xml` nas 3 línguas, gravar o INI mesclando com o conteúdo existente.
5. **Depois:** benchmark no RG Cube, otimizar a CPU por draw e limpar os logs `[DS1-…]`, nessa ordem, como está no handoff.
