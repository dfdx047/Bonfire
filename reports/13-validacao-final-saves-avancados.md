# 13 — Validação Final, Estabilidade Temporal e Closure da Release Bonfire v0.6.0

Data: 2026-12-13 · Branch local: `dev/bonfire-0.5` · HEAD de código antes deste fechamento: `170fd97`  
APK final gerado: `APK/versao-jogavel/Bonfire-v0.6.0.apk` (`versionName="0.6.0"`, `versionCode=14`, **122 MB**)

> Nenhuma alteração foi enviada ao GitHub (`git push`, `gh release` e postagens em issues não foram executados). O Odin 2 Mini (`192.168.1.68:5555`) permaneceu intocado. No Odin 3 (`192.168.1.247:5555`), `fan_mode=4` foi mantido e verificado do início ao fim.

---

## 1. Artefato Release Final (`APK/versao-jogavel/Bonfire-v0.6.0.apk`)

| Campo | Valor verificado |
|---|---|
| Arquivo | `APK/versao-jogavel/Bonfire-v0.6.0.apk` (122 MB via `ls -lh`) |
| Pacote / Versão | `com.dfdx047.bonfire`, `versionCode='14'`, `versionName='0.6.0'` (`aapt2 dump badging`) |
| Assinatura | `Verifies` (APK Signature Scheme v2 = `true`, DN `C=US, O=Android, CN=Android Debug`) |
| SHA-256 do certificado | `1a7325cfc351e27b9edf2882ace9ae2f1891989834de506e545c1f1a3fa9f532` |
| SHA-256 do APK | `d6d541dd6a1185cee2a30abc03d920a1b0291a13334e37583fdc645a620aac40` |
| `libVkLayer_bonfire_mali.so` | `b9427e6c1b9a8e2d87acd4b2b270c21358c2ac660c4feed2cd70b59f6aef7259` (idêntica entre `build/lab/ds3/mali/layer/libVkLayer_bonfire_mali.so` e `lib/arm64-v8a/libVkLayer_bonfire_mali.so` no APK, 608.048 B) |
| Build Gradle | `./gradlew assembleRelease -Pds.buildDs1=true -Pds.buildDs2=true -Pds.buildDs1Pc=true -Pds.buildDs3=true` (`BUILD SUCCESSFUL`) |

---

## 2. Matriz Final de Validação em Bancada (Gameplay Real 3D + Inspeção Visual)

Todas as capturas foram validadas em gameplay 3D real nos aparelhos físicos (com caminhada/rotação de câmera) e inspecionadas visualmente frame a frame.

| Aparelho / GPU / Resolução | Jogo | FPS / Frametime / 1% low | Render → Saída / Driver | Temp. observada | Áudio & Observações |
|---|---|---|---|---|---|
| **AYN Odin 3** (`Adreno 830`, `1920x1080`, `fan_mode=4`) | **DS1 Xbox** | **27–29 FPS** · `35,0–37,5 ms` | `2560x1440` (`4x`) → `1920x1080` swapchain | `49,7–61,0 °C` | **0 underruns** (11 vozes XMA); Undead Asylum limpo; `[movie]` `frpg_title.wmv` a `1920x1080` |
| **AYN Odin 3** (`Adreno 830`) | **DS1 PC** | **60,0 FPS** (cpu work `5,1–11,6 ms`, `draws=11.956..29.880`) | `DXVK v2.7.1-android-arm64` · stock Qualcomm `0.891.7` | `40,2–48,6 °C` | **Ressalva honesta de driver:** HUD/menus nítidos em Undead Asylum, mas cena 3D com pixelização/ruído no driver stock Qualcomm `0.891.7` (requer Turnip na camada AdrenoTools para cena 3D limpa) |
| **AYN Odin 3** (`Adreno 830`) | **DS2 Xbox** (5 min) | `t0`: **26 FPS** (`38,5 ms`, `1% 12`) → `t150`: **25 FPS** (`40,4 ms`, `1% 22`) → `t300`: **17 FPS** (`57,2 ms`, `1% 17`) | `2560x1440` (`draw_scale=2`, alvo `60 FPS`) · `AMD FSR 1 · Native` · `1920x1080` swapchain | `52,0–82,6 °C` (estabilizou em `57,4–67,5 °C`) | **0 underruns** em regime estacionário nos 5 min (14 vozes XMA; apenas 8 underruns na abertura fria do stream); Things Betwixt nítido; `VmRSS` estabilizou (`+275 MB`) |
| **AYN Odin 3** (`Adreno 830`) | **DS3** (5 min) | **60 FPS cravados** (`16,7 ms`, `1% 16,8–16,9 ms`) | `960x540 → 1920x1080` · `temporal` (`GSR 2`, `a8_1080p60`, `high`) · Turnip Gen8 V39-patched | `51,7–76,4 °C` | Cemetery of Ash nítido; `:ds3` `VmRSS` zerado de leak (`241,9 → 241,4 MB`); saída limpa via `Voltar à Fogueira` → `Confirmar saída` (`codigo 143`, **0 órfãos** `:ds3`/`libbbprobe.so`) |
| **Poco X6 Pro** (`Mali-G615`, `2712x1220`) | **DS1 Xbox** | **30 FPS** (`33,2–33,5 ms`, `1% 14 FPS`) | `960x540 → 1280x720` (`AMD CAS`) | — (sysfs restrito) | **0 underruns** (12 vozes XMA); corredor de Undead Asylum com tochas/texturas limpas (valida visualmente fix de **#5/#11**); arquivos temp removidos após teste |
| **Poco X6 Pro** (`Mali-G615`) | **DS2 Xbox** | **25–30 FPS** (`33,0–39,5 ms`, `1% 8–22 FPS`) | `960x540 → 1280x720` (`AMD CAS`) | — | **0 underruns** (16 vozes XMA); Things Betwixt 3D limpo; save original do Poco restaurado e validado via MD5 |
| **Poco X6 Pro** (`Mali-G615`) | **DS3** (`MALI_LOW`) | **16 FPS** (`63,6 ms`, `1% 77,3 ms`, `CPU 193%`) | Preset `MALI_LOW` embutido no release (sem `ds3_env.txt`) | — | **0 underruns**; correções de pass de sombra `4096x4096`, `ErrorDeviceLost` em câmera/caminhada e ANR/SIGSTOP no menu lateral; saída limpa com **0 órfãos `:ds3`** |
| **Xiaomi Mi A3** (`Adreno 610`, `1560x720`) | **DS1 Xbox + DRS** | **26–27 FPS** (`36,6–38,7 ms`) | DRS `50%..75%` de `1280x720` (`75% → 70% 896x504 → 55% 704x396 → 50% 640x360`) | `37,0–42,8 °C` | **0 underruns** (até 10 vozes XMA); cela de Undead Asylum 3D com DRS descendo dinamicamente no log |
| **Xiaomi Mi A3** (`Adreno 610`) | **DS2 Xbox + DRS** | **23–25 FPS** (`39,7–43,0 ms`) | DRS `50%..75%` de `1280x720` (`75% → 70% → 55% → 50% 640x360`) | `37,0–42,2 °C` | **0 underruns**; Things Betwixt 3D com descida dinâmica de DRS comprovada em log |
| **Xiaomi Mi A3** (`Adreno 610`) | **DS1 PC** | **60,0 fps** (menu) | Sanity check de boot/menu | `37,0–38,5 °C` | Boot limpo sem regressão |
| **Retroid Pocket 5** (`Adreno 650`, `1920x1080`) | **DS1 PC** | **47,9–53,1 FPS** (`draws=25.849..26.399`, menu `60,0 fps`) | `DXVK v2.7.1-android-arm64` · `Turnip 26.99.99` | `49,4–60,0 °C` | Undead Asylum 3D limpo e fluido |
| **Anbernic RG Cube** (`Mali-G57 r40p0`, `720x720`) | **DS1 PC** | **39,2–42,2 FPS** (`draws=9.456..10.191`) | Vulkan Mali | `44,4–49,1 °C` | Undead Asylum 3D limpo + overlay touch verificado |
| **Anbernic RG Cube** (`Mali-G57 r40p0`) | **DS3** (`MALI_LOW`) | **10–11 FPS** (limitação hardware/driver) | `libVkLayer_bonfire_mali.so` (fix `DebugUtils` `SIGSEGV`) | `36–48 °C` | **0 underruns**; entra no menu e em Cemetery of Ash sem `SIGSEGV`, mas exibe limitação conhecida do driver Mali-G57 r40p0 (quadrado sólido verde-oliva / baixa vazão de GPU) |

---

## 3. Estabilidade Temporal de 5 Minutos no Odin 3 (`fan_mode=4`)

### 3.1 DS2 Xbox (`2560x1440`, `souls_fps_limit=60`, Things Betwixt, `PID=23446`)

| Instante | `VmRSS` (`:game`) | `VmHWM` | Threads | `fan_mode` | Temp. térmicas (`/sys/class/thermal`) | Screenshot |
|---|---|---|---|---|---|---|
| `t=0s` | `1.110.760 kB` | `1.110.760 kB` | `76` | `4` | `52,0–66,8 °C` | `26 FPS` (`38,5 ms`) |
| `t=60s` | `1.184.908 kB` | `1.184.908 kB` | `76` | `4` | `57,8–72,6 °C` | — |
| `t=120s` | `1.264.872 kB` | `1.264.872 kB` | `76` | `4` | `61,2–82,6 °C` | — |
| `t=150s` | `1.306.472 kB` | `1.306.472 kB` | `76` | `4` | `63,5–79,9 °C` | `25 FPS` (`40,4 ms`) |
| `t=180s` | `1.328.136 kB` | `1.328.136 kB` | `76` | `4` | `62,4–76,0 °C` | — |
| `t=240s` | `1.370.076 kB` | `1.370.076 kB` | `76` | `4` | `58,6–70,2 °C` | — |
| `t=300s` | `1.386.044 kB` | `1.386.044 kB` | `76` | `4` | `57,4–67,5 °C` | `17 FPS` (`57,2 ms`) |

- Curva assintótica estável (`+275 MB` de aquecimento de cache/texturas em 5 min, zero crescimento descontrolado de threads ou memória), **0 underruns** em regime estacionário (`14` vozes XMA).

### 3.2 DS3 (`960x540 → 1920x1080`, `temporal` / `60 FPS`, Cemetery of Ash, `:ds3 PID=25731`)

| Instante | `VmRSS` (`:ds3`) | `VmHWM` (`:ds3`) | Threads | `fan_mode` | Temp. térmicas | Screenshot |
|---|---|---|---|---|---|---|
| `t=0s` | `241.956 kB` | `256.012 kB` | `30` | `4` | `51,7–74,1 °C` | `60 FPS` (`16,7 ms`, `1% 16,9 ms`) |
| `t=60s` | `237.528 kB` | `256.012 kB` | `30` | `4` | `53,6–73,3 °C` | — |
| `t=120s` | `234.620 kB` | `256.012 kB` | `30` | `4` | `54,0–73,3 °C` | — |
| `t=150s` | `240.868 kB` | `256.012 kB` | `30` | `4` | `56,3–76,4 °C` | `60 FPS` (`16,7 ms`, `1% 16,9 ms`) |
| `t=180s` | `232.252 kB` | `256.012 kB` | `30` | `4` | `54,3–72,9 °C` | — |
| `t=240s` | `245.336 kB` | `256.012 kB` | `30` | `4` | `54,7–73,7 °C` | — |
| `t=300s` | `241.380 kB` | `256.012 kB` | `30` | `4` | `55,1–74,1 °C` | `60 FPS` (`16,7 ms`, `1% 16,8 ms`) |

- Processo filho `libbbprobe.so` (`PID=25764`) estável em `2.845.236–2.859.404 kB` RSS.
- **Saída limpa via menu lateral (`Sessão` → `Voltar à Fogueira` → `Confirmar saída`):** `"Salvando e saindo (Quit Game)..."`, log `"saida pelo menu lateral: Quit Game do jogo concluido"` / `"DS3 terminou com codigo 143"`, retorno limpo à Launcher e `ps -A` confirmando **0 processos órfãos** (`:ds3` e `libbbprobe.so` encerrados).

---

## 4. Atualização dos 5 Aparelhos e Integridade dos Saves (`109/109 MD5SUMS`)

- **Release → Release (`adb install -r APK/versao-jogavel/Bonfire-v0.6.0.apk`):** Poco X6 Pro (`Success`), RG Cube (`Success`), Xiaomi Mi A3 (`Success`).
- **Debug → Release (migração segura via `/storage/emulated/0/BonfireHold` com checagem prévia de `BonfireHold/files/games` não vazio antes do `uninstall`):** Retroid Pocket 5 (`ds1_pc` preservado), AYN Odin 3 (`ds1`, `ds1_pc`, `ds2` preservados); nenhum resíduo de `BonfireHold` deixado.
- **Conferência completa pós-upgrade (`build/lab/saves-2026-12-13-backup/MD5SUMS.txt`):**
  - `odin3`: `40/40 OK`
  - `poco`: `25/25 OK`
  - `rgcube`: `2/2 OK`
  - `rp5`: `2/2 OK`
  - `mia3`: `40/40 OK`
  - **Total: `109/109 OK` (`mismatches=0`)**.
- **Higiene final da bancada:** todos os `.toml` originais e ausência de `ds3_env.txt`/`cvars.txt` conferidos; `versionCode=14` / `versionName=0.6.0` verificados nos 5 aparelhos; `am force-stop com.dfdx047.bonfire` executado em todos (`no_running_bonfire`); temperaturas em repouso (`Odin 3` `47,4–55,2 °C` com `fan_mode=4`; `RG Cube` `21,6–26,7 °C`; `RP5` `30,7–38,1 °C`; `Mi A3` `33,4–37,0 °C`; `Poco` bateria `32,7 °C`).
