# HANDOFF — Port Dark Souls PTDE (PC) → Android ARM64 (DFDRecomp + Bonfire)

> **Leia este arquivo primeiro.** É o ponto de partida para qualquer IA/dev continuar o trabalho.
> Atualizado em: 2026-12-10. Atualize a seção **Status atual** e **Próximos passos** sempre que avançar.

---

## 1. Objetivo
Portar **Dark Souls: Prepare To Die Edition (PC, 32-bit x86, Steamworks build 1480646)** para Android ARM64
usando a ferramenta de recompilação estática **DFDRecomp**, integrado ao launcher **Bonfire** (mesmo app
que já roda a versão Xbox 360). Metas:
- Rodar jogável no **RG Cube** (Mali-G57, sem BCn) e no **Xiaomi Mi A3**, mirando **60 FPS**.
- Launcher: **mesmo design/controles** do modo 360; só adicionar parte PC (gráficos, import de pasta/.zip, debug).
- Sincronização bidirecional `DarkSouls.ini` ↔ launcher (mudar no jogo reflete no launcher e vice-versa).
- Desbloqueio 60 FPS controlado por `DS1_PC_UNLOCK_FPS` / `DS1_PC_FPS_CAP`.
- Futuro: DS2 (32-bit) e DS3 (exigiria suporte 64-bit no DFDRecomp).

## 2. Regras do usuário (obrigatórias)
- **Tudo** dentro de `/home/dfdx047/AndroidStudioProjects` (nunca `/tmp`, nem pastas ocultas em `~`).
- APKs em `APK/debug/`, `APK/teste/`, `APK/versao-jogavel/` na raiz do projeto.
- Trabalhar de forma autônoma, testando direto no aparelho. Respostas em português.
- No RG Cube pode apagar ROMs/ISOs se faltar espaço (Slipstream, GTA, GT4, Forza; já apagamos `Download/UN6 A35.iso`).

## 3. Caminhos importantes
| O quê | Caminho |
|---|---|
| Projeto Android (Bonfire) | `/home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid` |
| Ferramenta de recomp | `/home/dfdx047/AndroidStudioProjects/DFDRecomp` (runtime em `runtime/src`, headers `runtime/include/dfd/rt`) |
| EXE original | `DarkSoulsAndroid/pc_source/DARKSOULS.exe` |
| Código gerado (recomp) | `DarkSoulsAndroid/pc/generated/` (`dfd_gen_XXXX.cpp`, `dfd_gen_table.cpp`) |
| Runtime específico DS1 | `DarkSoulsAndroid/pc/runtime/` |
| Build CMake (Android) | `DarkSoulsAndroid/pc/build/android-arm64` → `libds1pc.so` |
| Activity do jogo PC | `app/src/main/java/com/dfdx047/bonfire/game/PcGameActivity.kt` |
| Config do launcher | `app/src/main/java/com/dfdx047/bonfire/data/GameConfig.kt` |
| APK de teste | `APK/teste/DarkSoulsAndroid-PC-test.apk` |
| Logs/screenshots locais | `DarkSoulsAndroid/logs/` |
| Script de iteração | `DarkSoulsAndroid/pc/tools/rgcube_iter.sh` |

### Arquivos do runtime DS1 (`pc/runtime/`)
- `ds1_d3d9.cpp` — ponte D3D9 guest(32-bit COM) → **DXVK nativo Android** (padrão dxvk-native 1.9.2b; 2.7.1 opcional) (`libdxvk_android.so`). Emulação DXT→RGBA8 (Mali sem BCn), DDS loader, D3DX9.
- `ds1_win32.cpp` — HLE Win32 (arquivos, INI, mensagens, teclado, DirectInput, XInput, Sleep, QPC instrumentado).
- `ds1_overrides.cpp` — funções nativas que substituem/complementam o recomp (CRT MSVC: memcpy/memmove, atan2/exp/pow/log/sinh/cosh/tanh/fmod x87, `_cfltcvt_tab`, alvos indiretos não mapeados).
- `ds1_steam.cpp` — stubs Steamworks offline (`steam_RunCallbacks` limpo sem dump diagnóstico).
- `ds1_android_jni.cpp` — JNI (`nativeStart`, `nativeSendChar`, etc.).
- `ds1_runtime.hpp` — helpers (`arg`, `rd32`, `wr32`, `ret_cdecl`, `ret_stdcall`, `graphics_config()`).

## 4. Dispositivos
- **RG Cube**: `adb -s RGCUBE13528869` (tela `720x720`). Coordenadas `A=660 600`, `B=600 610`, `START=390 48`, D-pad `68 520 / 68 612 / 25 565 / 110 565`.
- **Xiaomi Mi A3**: USB `37b2869d7607` / **Wi-Fi ADB `adb -s 192.168.1.136:5555`** (tela `1560x720` landscape, SD665 / Adreno 610).
  - Save funcional `DRAKS0005.sl2` (personagem `"cn"`) no aparelho em `/sdcard/Android/data/com.dfdx047.bonfire/files/games/ds1_pc/` e backup em `pc_source/DRAKS0005.sl2`.
  - Coordenadas de toque Mi A3 (`1560x720`):
    - Overlay toggle (`A·MENU` ↔ `FULL`): `1452 38`
    - Modo `A·MENU`: `A=1436 600`, `B=1308 608`, `ST=850 48`, D-pad `148 525 / 148 648 / 106 568 / 190 568`
    - Modo `FULL`: `ST=952 60`, `A=1380 625`, `B=1490 515`, `X=1235 515`, `Y=1365 395`, `LB=105 290`, `LT=105 155`, `RB=1455 265`, `RT=1455 140`, `L-stick=215 545`, câmera `900 350`.
  - Sempre usar toque mantido em menus: `input swipe X Y X Y 180`.

## 5. Fluxo de build/teste
```bash
cd /home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid
# DXVK: padrão -Pds.dxvk=auto empacota os dois (pc/build/dxvk1 e pc/build/dxvk2-mali); =1 ou =2 empacota só um.
# O Gradle chama o build.sh se a lib não existir.
TMPDIR=$PWD/build/tmp ./gradlew :app:assembleDebug -Pds.buildDs2=true -Pds.buildDs1Pc=true --quiet
cp app/build/outputs/apk/debug/app-debug.apk APK/teste/Bonfire-0.5.0-dev-ds1pc-test.apk
adb -s <aparelho> install -r APK/teste/Bonfire-0.5.0-dev-ds1pc-test.apk
```
- O Gradle compila `libds1pc.so` (cmake em `pc/build/android-arm64`), aplica strip e empacota de
  `app/build/generated/ds1pc-jniLibs`. Não existe mais `app/src/main/jniLibs`.
- Teste rápido até o mundo (1920x1080: Odin 3, RP5): `DEV=<ip:porta> ENV="K=V;..." bash build/lab/odin_world.sh <nome>`.
  `ENV` (só debug) vira `setenv`, por exemplo `DS1_PC_DEBUG=1` ou `DS1_PC_FORCE_DXT_EMU=1`. FPS: linhas `[DS1-PERF]` em `logs/ds1_pc_last.log`.
- Drivers: DXVK 2.7 exige Vulkan 1.3. No Snapdragon, usar Turnip: o driver Qualcomm corrompe depth.
  Turnip T30 no Adreno 830 e R2/R3 no Adreno 6xx (`tools/drivers/`).
- Script legado RG Cube: `pc/tools/rgcube_iter.sh <nome>` (resultados em `logs/<nome>.png` e `logs/<nome>.log`).

## 6. Status atual (2026-12-06)
✅ **Validado no RG Cube e Xiaomi Mi A3 (`APK/teste/DarkSoulsAndroid-PC-test.apk`):**
- Boot → logos → Title → Main Menu → Create Character → **Northern Undead Asylum 3D** renderizando corretamente (save `"chosen"` no RG Cube; save `"cn"` no Mi A3).
- **Unlock 60 FPS + `dt` dinâmico** (`DS1_PC_UNLOCK_FPS` / `DS1_PC_FPS_CAP`):
  - Menus e Title rodam a **60,0 FPS** (`cpu=3,6ms`) com velocidade 1,0× normal e `dt` dinâmico `[0.004, 1/15]` em `sub_00F91770` (`0x011E7E90` / `0x011E7CF0`).
- **Correções recentes aplicadas e verificadas:**
  - `ds1_overrides.cpp`: mapeados handlers CRT x87 pendentes (incl. correção de `SIGSEGV` `0x00ACF984` ao abrir a porta da cela).
  - `ds1_d3d9.cpp`: fast-path lock-free `host_ptr<T>`, integração `adrenotools` (`dxvkAndroidSetInstanceProcAddr`), `EnumAdapterModes` (incl. `640x360`, `800x450`, `1024x576`, `1280x720`).
  - `ds1_win32.cpp` + `GameConfig.kt`: `GetDesktopWindow` retorna `kHwndDesktop` (`>= 1920x1080` em `GetClientRect`), eliminando o crash de `640x360`; sincronização bidirecional de 4 seções em `DarkSouls.ini`.
  - `ds1_steam.cpp`: removido dump diagnóstico de `steam_RunCallbacks` que causava `SIGSEGV` aleatório em `0x2000000032` no boot.
- **QA completo no Undead Asylum (Mi A3):**
  - Chave coletada, porta da cela aberta (`"Used Dungeon Cell Key"`), corredor percorrido até o Hollow.
  - Todos os botões verificados visualmente: `A`, `B` (roll/consumo de stamina), `Y` (two-hand), `RB/R1`, `RT/R2`, `LB/L1`, `LT/L2`, `X`, `D-pad`, `ST` (pause → System → Options / PC settings / Quit), `L-stick` e câmera touch.

## 7. Medições no Xiaomi Mi A3 (`192.168.1.136:5555`, SD665 / Adreno 610)

### Comparação de drivers Vulkan (Undead Asylum 3D, `800x450`)
| Driver | Lib / API | BCn HW | Visual 3D | FPS (3D) | Observação |
|---|---|---:|---|---|---|
| Sistema Qualcomm `512.502.0` | Vulkan `1.1.128` | NÃO | Tela preta | — | Inutilizável no PC |
| **`Turnip v27.0.0-R3`** (**ativo**) | `libvulkan_freedreno.so` (Vulkan `1.4.368`) | SIM | Limpo | **12,4–13,2** | `logs/mia3_r3_450p.png` (**melhor**) |
| `Turnip 25.1.0 T19-toasted` | `vulkan.purple.so` (Vulkan `1.4.305`) | SIM | Limpo | 11,8–12,5 | `logs/mia3_t19_450p.png` |

### Comparação de resoluções (`Turnip v27.0.0-R3`, Undead Asylum 3D)
| Config (`ds1_pc.toml`) | Resolução DXVK real | FPS (3D) | Evidência | Observação |
|---|---|---:|---|---|
| `1280x720` | `1280x720` | 10,9–12,1 | `logs/mia3_t19_720p.png` | `~550` draws/frame |
| `1024x576` | `1024x576` | **12,7–13,0** | `logs/mia3_r3_576p.png` | `Device::Reset(1024x576)` |
| `800x450` (padrão no aparelho) | `800x450` | **12,4–13,2** | `logs/mia3_r3_450p.png` | Menor resolução nativa aceita pela tabela do jogo |
| `640x360` | `1920x1080` (fallback) | 11,6–11,8 | `logs/mia3_r3_1080p_3d.png` | Sem crash; tabela fixa do `DARKSOULS.exe` começa em `800x450`, então o jogo usa desktop `1920x1080` |

- **Gargalo atual no Mi A3:** CPU (`cpu(work)` ~55–61 ms com ~480–550 draws/frame em DXVK + DFDRecomp single-thread main loop no SD665). O GPU/Present (`~20 ms` em `800x450`) não é o único limitante; reduzir sobrecarga de CPU por draw/frame é necessário para subir além de ~13 FPS no Mi A3.

## 8. Próximos passos (ordem)

> **Estado em 2026-12-10:** o DS1 PC está no release `APK/versao-jogavel/Bonfire-v0.6.0.apk` (a v0.5.0 não foi
> publicada; a 0.6.0 soma ZeroFG 2x/4x, DRS e DS1 Xbox 1080p, `reports/05` e `07`), validado por cima da anterior. RG Cube 40–42 FPS (DXVK 1.9.2b), RP5 47–48, Odin 3 60 (Turnip), Mi A3 13. Os itens 1 e 4
> abaixo estão cumpridos. Visão geral e pendências: `reports/00`–`07` e `PROGRESS.md`. Suporte x64 no DFDRecomp:
> só o front end (`fe981f8`, `DFDRecomp/docs/x64.md`). O `--emit` do DS1 continua idêntico.
> No release o receptor de comandos por broadcast não existe: navegue por toque (botões do overlay segurados
> por 200–250 ms, porque o `input keyevent` é rápido demais para o jogo ler).
>
> **Sprint final v0.6.0 (`reports/09`):** o APK leva os dois DXVK e o runtime escolhe no boot (2.7.1 com Vulkan 1.3 +
> maintenance5, exceto Adreno 6xx de entrada; `DS1_PC_DXVK=1|2` força). Overlay com troca automática MENU/COMBATE
> (`ds1_game_state.cpp`), pacote PT-BR por sobreposição no dvdbnd (`ds1_ptbr_overlay.cpp`, `DS1_PC_PTBR=1`,
> ferramenta `pc/tools/ds1_bdt_extract.py`), vazamento dos wrappers D3D9 corrigido (`objs=` na linha `[DS1-PERF]`).
> Scripts de bancada: `build/lab/odin_world.sh` (entra no mundo), `build/lab/ds1pc_stability.sh` (30 min).

1. **RG Cube (60 FPS unlock):** retestar no RG Cube com o APK atual (`APK/teste/DarkSoulsAndroid-PC-test.apk`) para medir ganho após unlock 60 FPS e fast-path `host_ptr`.
2. **Otimização CPU (`cpu(work)`):** reduzir overhead D3D9→DXVK e dispatch DFDRecomp por draw para destravar FPS no SD665 e RG Cube; investigar suporte opcional a downscale abaixo de `800x450` caso queira `640x360` real.
3. **Launcher & UX:** auto-troca `A·MENU` ↔ `FULL` ao entrar no 3D no modo PC, botão IME no `InGameSideMenu.kt`, importação de pasta PC e `.zip` direto na UI.
4. **Limpeza & Release:** remover logs de diagnóstico (`[DS1-RT-TEX]`, `[DS1-PP]`, `[DS1-QPC-PROF]`, etc.) após validação nos dois aparelhos e gerar build em `APK/versao-jogavel/`.
5. **Próximos jogos:** avaliar DS2 (32-bit) e suporte 64-bit no DFDRecomp para DS3.

## 9. Dicas técnicas
- Erro `[DFD-ICALL] ERRO: alvo indireto nao mapeado 0xXXXXXXXX` = função não descoberta pelo recomp. Desmonte com
  `objdump -d -M intel --start-address=0x... --stop-address=0x... pc_source/DARKSOULS.exe` e implemente em
  `ds1_overrides.cpp` (registrar em `register_ds1_extra_functions()`), ou aponte para o `sub_` gerado existente.
- Convenções: `ret_cdecl(ctx,val)`, `ret_stdcall(ctx,nargs,val)`; retorno manual: `eip_atual = rd32(esp); esp += 4 (+args)`.
- x87: `dfd::rt::x87_pop/x87_push(ctx.x87, double)`.
- Imports/IAT: ver tabela em `pc/generated/dfd_gen_table.cpp` (ex.: QPC IAT `0x010CC250`, Sleep `0x010CC208`, timeGetTime `0x010CC334`).
- Espaço no RG Cube costuma acabar (`INSTALL_FAILED_INSUFFICIENT_STORAGE`) — liberar ISOs em `/sdcard/Download`.
