# 07 — Validação final, issues e releases v0.5.0 / v0.6.0

Data: 2026-12-10 · Branch `dev/bonfire-0.5` (50 commits sobre a `main` pública `4e33f19`, que é o v0.4.5; a sprint
final da v0.6.0 está na seção "Sprint final" abaixo).

Estado: a v0.6.0 é a versão a publicar. A v0.5.0 ficou só como base de validação e não será publicada. Nada foi
enviado ao GitHub ainda: push, release e respostas às issues aguardam autorização do desenvolvedor.

## APK v0.5.0 (base da validação nos 5 aparelhos; não publicada)

| Campo | Valor |
|---|---|
| Arquivo | `APK/versao-jogavel/Bonfire-v0.5.0.apk` (105 MB; o debug tem 240 MB) |
| Versão | `versionName 0.5.0`, `versionCode 13` (antes 0.4.5 / 12) |
| Pacote | `com.dfdx047.bonfire` |
| Assinatura | Certificado SHA-256 `1a7325cf…3fa9f532`, o mesmo do v0.4.4 e do v0.4.5 |
| SHA-256 do APK | `25d397a8220cd5155c11eb9e24e4546e204414d374eb12f258b49961ec0975f6` |
| Conteúdo | DS1 e DS2 (Xbox), DS1 PC (`libds1pc.so` + DXVK 1.9.2b), chip DS3 |

### `adb install -r` por cima da versão anterior (dados preservados)

| Aparelho | Resultado | Saves/toml antes → depois | Tamanho dos dados (KB) antes → depois |
|---|---|---|---|
| Mi A3 | Success, 0.5.0 | 5 → 5 | 16.018.231 → 16.018.243 |
| RG Cube | Success, 0.5.0 | 2 → 2 | 3.430.979 → 3.430.979 |
| Odin 3 | Success, 0.5.0 | 5 → 5 | 15.637.397 → 15.637.397 |
| RP5 | Success, 0.5.0 | 2 → 2 | 3.446.003 → 3.446.003 |
| Poco X6 Pro | Success, 0.5.0 | 1 → 1 | 8.179.607 → 8.179.611 |

A diferença de poucos KB vem do log do app, escrito na abertura. Em todos os aparelhos o save existente carregou
direto no release.

## FPS antes × depois

"Antes" é a medição de base deste ciclo (reports 01, 02 e 04). O DS1 PC não existia no v0.4.5. "Depois" é o APK
release 0.5.0, no mundo, com o save do aparelho, aberto pelo launcher como um usuário faria.

| Aparelho / GPU / driver | Jogo | Antes | Depois (v0.5.0 release) | Imagem |
|---|---|---|---|---|
| Odin 3 / Adreno 830 / Qualcomm | DS2 | 60 FPS | **60 FPS** (1.799 quadros em 30 s) | limpa |
| Mi A3 / Adreno 610 / Turnip | DS2 | 19,6–21 FPS | **20,4 FPS** (612 quadros em 30 s) | limpa |
| Poco X6 Pro / Mali-G615 | DS2 | 29–30 FPS, GPU 31,3–32,6 ms | **29,0 FPS** (teto 30), GPU 31,0 ms | limpa |
| RG Cube / Mali-G57 | DS1 PC | crash (DXVK 2.7.1) | **40–42 FPS**, cpu(work) 12,9 ms | limpa |
| RP5 / Adreno 650 / Turnip | DS1 PC | 48 FPS | **47–48 FPS**, cpu(work) 17,6 ms | limpa |
| Odin 3 / Adreno 830 | DS1 PC | 60 FPS, 11,7 ms | 60 FPS, 11,5 ms (debug, `4401928`) | limpa (Turnip) |
| Mi A3 / Adreno 610 | DS1 PC | 12,8–13,0 FPS | 13,0 FPS (debug) | limpa |

Adreno/Turnip: nenhuma regressão (Odin 3 e RP5 iguais à base). O release liga R8 e `shrinkResources`. A UI do
launcher, os toques do overlay e o menu lateral funcionaram nos cinco aparelhos.

Observação de teste: no release, o receptor de comandos por broadcast (`...bonfire.CMD`) não responde, porque é só
do debug. A navegação de teste foi feita por toque.

## Issues

Nenhuma resposta foi postada ainda: os commits estão só na branch local `dev/bonfire-0.5`, e a v0.6.0 ainda não foi
publicada. Os textos abaixo estão prontos para quando a branch e o release subirem.

| Issue | Correção | Validada em aparelho? | Resposta |
|---|---|---|---|
| #7 DS2 pede segundo disco | `ca69ea9`: Title ID do `default.xex` conferido ao importar | Sim, RP5 (Disco 2 recusado com mensagem clara) | Pronta (PT-BR) |
| #9 Jogo fecha ao abrir (moto g56) | `ca69ea9`: o mesmo teste (XEX 4D53082D de outro título) | Sim, mesmo caminho de código do #7 | Pronta (PT-BR) |
| #10 Som engasgando e glitches (Mali-G615) | `f47dc08` (ritmo do áudio), `50e4e1f` (log "Failed in backend"), `b1cc7bd` (resumo dos draws pulados) | Áudio: A/B no Poco (mesma GPU), 0 underruns; com 8 processos queimando CPU, blocos repetidos 4 → 0 com a prioridade nova (reports/02 item 3). Render tardio/pisca (shaders, P6): **não corrigido** | Pronta (EN), deixa claro o que falta |
| #5 Bugs visuais DS1 (Poco X6 Pro) | `b5e4aab` (preset Mali) | Só no DS2 do Poco (o Poco não tem DS1) | Não responder ainda |
| #11 DS1 não abre; iluminação no DS2 | `b5e4aab` provável | Sem log, sem aparelho do autor | Não responder ainda |
| #8 A25 Mali-G68 trava, toque fecha | `e4db63f`, `8f65024` | Não reproduzido | Não responder ainda |
| #12 S24 Ultra: luzes piscando no DS2 (nova, 2026-12-10) | — | **Não reproduz** no Odin 3 (Adreno 830, driver Qualcomm): 16 capturas no mundo, luminância de 30,7 a 32,1, variação suave | Não responder ainda; precisa de log e do local |

### Textos prontos

**#7 (PT-BR)**
> Corrigido no commit `ca69ea9`, disponível na v0.6.0. Causa: o importador aceitava qualquer `default.xex`, então o
> Disco 2 do DS2 (Title ID FFED2000) entrava como jogo principal, e o jogo pedia o "segundo disco". Agora o Title ID
> é conferido na importação e na tela de jogos. Se o disco errado for importado, aparece "Jogo errado no slot:
> Title ID FFED2000 (esperado 465307E4)" e o jogo não abre com ele. Importe o Disco 1 como jogo e o Disco 2 pelo
> botão "Importar Disco 2 / DLC". Validado num Retroid Pocket 5.

**#9 (PT-BR)**
> Pelo log, o `default.xex` importado é de outro título (Title ID 4D53082D), não do Dark Souls. Por isso faltava uma
> função e o jogo fechava na hora. Desde o commit `ca69ea9` (v0.6.0), o Bonfire confere o Title ID ao importar e
> mostra "Jogo errado no slot" com o ID esperado, em vez de abrir e fechar. Confira se a ISO/pasta é do Dark Souls
> do Xbox 360 (DS1: 4E4D083A; DS2: 465307E4).

**#10 (EN)**
> Thanks for the logs. Two of the causes are fixed in v0.6.0. The visual pop-in/flicker is not fixed yet.
> - **Audio stutter**: the audio callbacks are now paced, and the audio threads run with higher priority
>   (`f47dc08`, ported from ds2-sotfs-recomp). On a Poco X6 Pro (same Mali-G615 as yours), a 30 s capture had
>   0 underruns. With the CPU under heavy load, repeated audio blocks went from 4 to 0.
> - **Log flood**: your logs had up to ~9,000 "Failed in backend" lines per second, one per skipped draw. These
>   are now one summary line per second (`50e4e1f`, `b1cc7bd`), which removes the I/O spikes they caused.
> - **Late rendering / flicker**: this is shader translation happening while the frame is drawn (up to 722 ms in
>   your log). The fix (async translation plus a shader cache) is larger and is still in progress.
>
> If you try v0.6.0, please attach a new log (More → Share logs).

## Notas de release v0.6.0 (EN, no formato do v0.4.5)

**Download:** `Bonfire-v0.6.0.apk` (Android 11+, ARM64). **Installs directly over `Bonfire-v0.4.5.apk`** (same
package and signing key; saves and game files are preserved).

### What's new
- **Dynamic resolution (DS1/DS2)**: new option under Graphics. At 540p or 720p, the resolution drops (down to 360p)
  when the GPU can't hold your frame rate, and goes back up when there's headroom. With FrameGen on, it targets the
  game's base frame rate.
- **FrameGen presets and 4x**: Performance / Balanced / Quality, plus a 2x/4x multiplier (4x = 30→120 on 120 Hz
  screens; falls back to 2x by itself on 60 Hz screens).
- **DS1 at 1080p** (Xbox 360 version), like DS2.
- **Dark Souls: Prepare to Die Edition (PC) on Android**: DFDRecomp static recompilation + DXVK. The DXVK version is
  picked per device (2.7.1 when the Vulkan driver has 1.3 + maintenance5, 1.9.2b otherwise). 40–42 FPS on an RG Cube
  (Mali-G57), 52 FPS on a Retroid Pocket 5 (Turnip), 60 FPS on an Odin 3 (Turnip).
- **DS1 PC**: on-screen controls switch between menu and combat layouts automatically (like the Xbox version); a
  PT-BR text pack can be loaded on top of the game files without touching them; memory leak fixed (long sessions
  no longer grow ~7–9 MB per minute).
- **DS2 shader stutter**: new shaders are translated on the pipeline creation threads; the worst hitch with an empty
  shader cache dropped from 915 ms to 346 ms on a Poco X6 Pro.
- **Adreno 6xx (Turnip)**: resolves skip the guest memory write: Mi A3 DS2 20 → 24 FPS, DS1 24 → 28.6 FPS.
- **Lower CPU use in DS2**: the GPU wait loop sleeps instead of spinning; the kernel object table has its own lock.
- **DS2 at 1080p** (new resolution option), and the game's own render size can be set per device.
- **DS2 audio stutter fixed** on Mali (paced audio callbacks, audio thread priority) (#10).
- **Disc 2 / wrong game detection**: the Title ID is checked on import (#7, #9).
- **Mali preset safer**: no fp16 pixel shaders, no R11G11B10 / host 2x→1x shortcuts (same FPS, fewer visual risks).
- **DS2 fixes from ds2-sotfs-recomp**: float24 depth bias / oDepth, compute outside render passes.
- **Big-core pinning** of GPU command processing on 1+3+4 SoCs; lower priority for pipeline compilation.
- **Log flood removed** ("Failed in backend" → one line per second).
- **DS3 chip** in the launcher (opens the DS3 Recomp PS4 port when installed).

## v0.6.0 (substitui a v0.5.0, que não chegou a ser publicada)

| Item | Valor |
|---|---|
| Arquivo | `APK/versao-jogavel/Bonfire-v0.6.0.apk` (107 MB), sha256 `51e73510…aeae19c647` (build final da sprint; o build da manhã, `5902e0fa…`, foi substituído) |
| Versão | `versionName 0.6.0`, `versionCode 14`; mesma chave (SHA-256 `1a7325cf…`) |
| Novo desde a v0.5.0 | ZeroFG 2x/4x + presets (`da30901`), DRS (`3b5f25c`), DS1 1080p (`7587f4a`); `reports/05` |

Validação da release (`adb install -r` por cima, dados preservados):

| Aparelho | Teste | Resultado |
|---|---|---|
| Odin 3 (Adreno 830) | DS2 com o toml do aparelho, no mundo | 60 FPS, imagem igual à v0.5.0, sem erro Vulkan |
| Poco X6 Pro (Mali-G615) | DS2 com o toml do aparelho | Boot, título, menu e filme de abertura sem erro Vulkan |

- **Poco:** na primeira tentativa o jogo fechou com "Permission denied" no save. Não era regressão: o save restaurado
  por `adb` na validação da v0.5.0 tinha ficado com dono `shell` e sem acesso para o app. As permissões foram
  corrigidas, e o save conferido com o backup nos 25 arquivos.
- **Toques do Poco:** a sequência de toques entrou em Novo Jogo. `USER_DATA` e `USER_DATA16` foram devolvidos ao
  conteúdo original.
- **Debug, antes da release:** os testes de ZeroFG 4x, DRS e DS1 1080p estão em `reports/05`.
- **Outros aparelhos:** DS1 PC (RG Cube, RP5) não usa o SDK do Xenos, que é onde está o código novo. Não foi
  retestado.

## Sprint final v0.6.0 (autônoma)

Versão travada em 0.6.0 / code 14, mesma chave. Nada enviado ao GitHub. Release instalado com `adb install -r` nos 5
aparelhos (Odin 3, Poco X6 Pro, RG Cube, RP5, Mi A3): instalação ok e arquivos de save idênticos (md5) antes e
depois em todos.

### Estado por frente

| Frente | Entregue | Não entregue | Relatório |
|---|---|---|---|
| 1. DS3 | Recompilação no PC a partir dos PKGs; boot até o jogo no Odin 3 (~14 FPS, 1080p) | `SoulsGame.DS3` embutido (4–7 semanas); Mali sem suporte no runtime de origem | `reports/08` |
| 2. DS1 PC | Troca automática do overlay, pacote PT-BR por sobreposição, DXVK automático, logs `[DFD-*]` só em depuração, vazamento corrigido, opções gráficas conferidas, 30 min no RG Cube | Pacote PT-BR real (não existe); otimização de pontos quentes além do vazamento | `reports/09` |
| 3. DS2 | Tradução de shaders assíncrona, espera da GPU dormindo, trava da tabela de objetos, resolve sem memória no Turnip a6xx, DRS conferido no Mi A3 | Mi A3 ≥ 30 FPS (24,4); Poco 720p60 (GPU ~30 ms); RG Cube (sem espaço); `present_pre_rotation` | `reports/10` |
| 4. Validação/release | APK release nos 5 aparelhos, saves preservados, jogo aberto pelo launcher no Poco, RG Cube e Mi A3 | — | este |

### FPS no fim da sprint (no mundo, save do aparelho)

| Aparelho / GPU / driver | Jogo | Antes da sprint | Fim da sprint | Imagem |
|---|---|---|---|---|
| Mi A3 / Adreno 610 / Turnip | DS2 (640x360) | 20,2 FPS | **24,4 FPS** (10 min, debug); **23,0 FPS** (release, pelo launcher) | limpa |
| Mi A3 / Adreno 610 / Turnip | DS1 Xbox | 24,0 FPS | **28,6 FPS** | limpa |
| Poco X6 Pro / Mali-G615 | DS2 (960x544) | 28,1–28,3 FPS | 28,3–28,7 FPS; pior travada de shader 915 → 346 ms | limpa |
| Odin 3 / Adreno 830 / Qualcomm | DS2 | 60 FPS | **60 FPS** | limpa |
| RP5 / Adreno 650 / Turnip | DS1 PC | 47,4 FPS | **52,5 FPS** (DXVK 2.7.1) | limpa |
| RG Cube / Mali-G57 | DS1 PC | 40–42 FPS | **39,9–41 FPS** (release, pelo launcher) | limpa |
| Odin 3 / Adreno 830 / Qualcomm | DS1 PC | 60 FPS | 60 FPS | corrompida (driver Qualcomm, igual a antes; limpa com Turnip) |

### Changelog da sprint

| Commit | O quê |
|---|---|
| `3e05808` | DS1 PC: troca automática do overlay e pacote PT-BR por sobreposição no dvdbnd |
| DFDRecomp `2a3b04f` | Logs `[DFD-SLEEPEX]`/`[DFD-READ]`/`[DFD-THREAD-*]` só com `DFD_LOG_LEVEL >= 2` |
| `b24d926` | `reports/08` (DS3) |
| `6326ad0` | DS2: tradução de shaders assíncrona, espera da GPU dormindo, trava própria da tabela de objetos (patch 0217) |
| `a3336f1` | DS1 PC: DXVK 1.9.2b/2.7.1 escolhido pelo driver Vulkan |
| `18549f9` | DS1 PC: vazamento de memória nos wrappers D3D9 |
| `96b60d0` | Turnip a6xx: resolve sem escrever a memória do guest |
| `9482222` | `reports/09` e `reports/10` |

### Riscos conhecidos

- `swordman_skip_memory_turnip` liga em todo a6xx com Turnip. Só o Adreno 610 foi testado (DS1 e DS2).
- No Odin 3 com o driver stock Qualcomm (`0.891.7`), o DS1 PC roda a `60,0 FPS` com HUD limpo, mas a cena 3D apresenta artefatos de pixelização; com Turnip a imagem 3D fica limpa (ex.: RP5 com `Turnip 26.99.99` a `47,9–53,1 FPS`).
- No Anbernic RG Cube (`Mali-G57 r40p0`), o fix de `DebugUtils` na `libVkLayer_bonfire_mali.so` elimina o `SIGSEGV` inicial e permite entrar em Cemetery of Ash (`0` underruns), porém a GPU/driver limita o jogo a `10–11 FPS` com quadrado sólido verde-oliva.

---

## Fechamento Final da Release Bonfire v0.6.0 (2026-12-13)

Detalhes completos de bancada, 5 minutos de estabilidade temporal (`VmRSS`, térmicas, áudio), screenshots inspecionados, upgrade dos 5 aparelhos e conferência `109/109` em [`reports/13-validacao-final-saves-avancados.md`](file:///home/dfdx047/AndroidStudioProjects/DarkSoulsAndroid/reports/13-validacao-final-saves-avancados.md).

### Artefato final (substitui o build provisório de 10/12)

| Campo | Valor final |
|---|---|
| APK | `APK/versao-jogavel/Bonfire-v0.6.0.apk` (**122 MB**) |
| Versão / Pacote | `com.dfdx047.bonfire` · `versionName="0.6.0"` · `versionCode=14` |
| SHA-256 do APK | `d6d541dd6a1185cee2a30abc03d920a1b0291a13334e37583fdc645a620aac40` |
| Certificado v2 | `1a7325cfc351e27b9edf2882ace9ae2f1891989834de506e545c1f1a3fa9f532` (mesma chave da v0.4.4 / v0.4.5) |
| `libVkLayer_bonfire_mali.so` | `b9427e6c1b9a8e2d87acd4b2b270c21358c2ac660c4feed2cd70b59f6aef7259` (embutida em `lib/arm64-v8a/`) |
| Upgrade 5/5 aparelhos | Poco, RG Cube e Mi A3 via `adb install -r`; Odin 3 e RP5 via migração `BonfireHold`. **109/109** arquivos de save verificados contra `MD5SUMS.txt` (`mismatches=0`) |

### Resumo Antes × Depois (Fechamento v0.6.0)

| Frente / Aparelho | Antes (`v0.4.5` / início do ciclo) | Depois (`v0.6.0` final validado) |
|---|---|---|
| **Odin 3** · DS3 (`1080p`) | ~14 FPS / sem integração completa no launcher | **60 FPS cravados** (`16,7 ms`, `1% 16,8–16,9 ms`, `960x540 → 1920x1080 temporal`, Turnip Gen8 V39), 5 min estável (`VmRSS` `:ds3` `241 MB`, 0 órfãos no `Quit Game`) |
| **Odin 3** · DS2 Xbox (`2560x1440`, `60 FPS`) | Base 720p60 | **25–26 FPS** em `2560x1440` (`t300 17 FPS`), 5 min estável (`VmRSS 1,11→1,38 GB`, **0 underruns** estacionários) |
| **Odin 3** · DS1 Xbox (`2560x1440`) | Base 720p30 | **27–29 FPS** (`35,0–37,5 ms`), `1920x1080` swapchain, **0 underruns**, filme `frpg_title.wmv` a `1080p` |
| **Poco X6 Pro** · DS3 (`Mali-G615`) | Crash de `4096x4096` shadow / `ErrorDeviceLost` / ANR no menu lateral / dependia de `ds3_env.txt` | **16 FPS** (`63,6 ms`, preset `MALI_LOW` embutido, **0 underruns**, saída limpa com **0 órfãos `:ds3`**) |
| **Poco X6 Pro** · DS1 & DS2 Xbox | Audio stutter (#10), duvidas visuais no Mali (#5/#11) | DS1 Xbox **30 FPS** (`960x540 → 720p AMD CAS`, iluminação limpa); DS2 Xbox **25–30 FPS**, **0 underruns** |
| **RG Cube** · DS3 (`Mali-G57 r40p0`) | `SIGSEGV` imediato no boot | Boot limpo até Cemetery of Ash (**0 underruns**), limitação documentada (`10–11 FPS` / quadrado verde-oliva do driver) |
| **RG Cube & RP5** · DS1 PC | Crash DXVK 2.7.1 no Mali-G57 (`RG Cube`); ~47 FPS no RP5 | RG Cube **39,2–42,2 FPS** estável; RP5 **47,9–53,1 FPS** (`DXVK v2.7.1`, `Turnip 26.99.99`) |
| **Xiaomi Mi A3** · DS1 & DS2 Xbox + DRS | Sem DRS; ~20 FPS no DS2 e ~24 FPS no DS1 | DRS vivo confirmado (`75% → 50%` `640x360`): **26–27 FPS** no DS1 e **23–25 FPS** no DS2, **0 underruns** |
| **Launcher / DeX / Janela Livre (#14)** | Controles/overlay tortos em `1080x1080`; Voltar em Configurações não voltava à Fogueira | Layout/viewport corrigidos em `1080x1080` e Voltar retornando direto à Home (`acc34d8`) |

### Mapa Completo de Issues (#5, #8, #10, #11, #12, #13, #14) + Triagem dos 4 Logs do Discord

| Item / Origem | Diagnóstico e Evidência | Status na `v0.6.0` | Ação / Resposta sugerida |
|---|---|---|---|
| **#5** Bugs visuais DS1 (Poco X6 Pro / Mali-G615) | Validado ao vivo no **Poco X6 Pro** com DS1 Xbox em Undead Asylum (`30 FPS`, `960x540 → 720p`, iluminação de tochas e texturas limpas, **0 underruns**) + preset Mali seguro (`b5e4aab`) | **Corrigido e validado no aparelho** | Pronta (PT-BR/EN) |
| **#8** Galaxy A25 (`Mali-G68`) trava / toque fecha | Ripple/toque curto no menu lateral fechava (`e4db63f`/`8f65024`); logs do Galaxy A35 (`Mali-G68`, Android 15/17) mostram `XThread::Execute - No function registered` por XEX errado | **Corrigido toque/overlay + checagem Title ID** (`ca69ea9`); aguarda reteste do autor sem menu aberto | Pedir novo log na v0.6.0 |
| **#10** Som engasgando e glitches (`Mali-G615`) | Ritmo de áudio + prioridade (`f47dc08`) zerou underruns no Poco (**0 underruns** em DS1/DS2/DS3); flood de log removido (`50e4e1f`, `b1cc7bd`); tradução assíncrona reduziu hitches | **Áudio e flood corrigidos; pop-in residual parcial** | Pronta (EN) |
| **#11** DS1 não abre; iluminação DS2 | Preset Mali sem fp16/7e3/host_2x (`b5e4aab`), `float24 depth/oDepth` (`4c36c45`), validação de Title ID na importação; DS1 e DS2 validados no Mali-G615 limpos | **Endereçado no código e validado no Poco** | Pedir confirmação/log na v0.6.0 se persistir |
| **#12** S24 Ultra luzes piscando no DS2 | Não reproduzido em Adreno 830 (`Odin 3`, 5 min estável em Things Betwixt) nem em Mali-G615 | **Não reproduzido / aguardando log e local** | Manter aberta aguardando log e região |
| **#13** Solicitação / tracking DS3 | DS3 integrado no Bonfire (`Ds3GameActivity`, perfis 8xx/7xx/6xx/Mali, `MALI_LOW` embutido, saída limpa 0 órfãos) | **Entregue na `v0.6.0`** (Adreno 830 a 60 FPS; Mali-G615 16 FPS; Mali-G57 experimental) | Pronta |
| **#14** Overlay DS1 em modo DeX / janela livre | Viewport e `TouchControlsView` recalculados corretamente em `wm size 1080x1080` + correção do Voltar das Configurações (`acc34d8`) | **Corrigido e validado em `1080x1080`** | Pronta |
| **Discord Log 1** (`Bonfire-logs-20261210-092928.zip`) | Xiaomi `2412DPC0AG` (`MT6899` / `Mali-G720 MC7`, Android 16, Launcher `0.4.5`) rodando `mali-panvk-27.0.0-devel-r10` com `7e3→B10G11R11` e `2x→1x` ativos | **Mitigado na `v0.6.0`** (preset Mali seguro desliga `7e3`/`fp16`/`host_2x`, driver system recomendado) | Responder orientando atualizar para v0.6.0 com driver do sistema |
| **Discord Log 2** (`Bonfire-logs-20261210-231133.zip`) | Samsung `SM-A356E` (Galaxy A35, `Mali-G68`, Android 15, Launcher `0.4.3`) com `XThread::Execute - No function registered at 826725E8` | **Resolvido na `v0.6.0`** (validador de Title ID `4E4D083A` bloqueia ISO/XEX errado na importação) | Orientar reimportar pasta/ISO correta do DS1 Xbox |
| **Discord Log 3** (`device_info.txt`) | Samsung `SM-A356E` (Galaxy A35, `Mali-G68`, Android 17 API 37, Launcher `0.4.5`) sem suporte Turnip (`Turnip UNSUPPORTED`) | **Triado** (mesmo aparelho do Log 4) | Usar driver do sistema na v0.6.0 |
| **Discord Log 4** (`ds2_last.log`) | Samsung `SM-A356E` (`Mali-G68 v1.r38p1`) falhando com `XThread::Execute - No function registered at 92042B00` ao iniciar DS2 | **Resolvido na `v0.6.0`** (Title ID check `465307E4` na importação/slot impede XEX incompatível) | Orientar reimportar Disco 1 válido de DS2 Xbox |

### Textos prontos adicionais (#5, #8, #11, #12, #13, #14)

**#5 / #11 (EN/PT-BR)**
> **PT-BR:** Validado diretamente no **Poco X6 Pro (Mali-G615)** na v0.6.0: tanto Dark Souls 1 quanto Dark Souls 2 (versão Xbox 360) abrem e rodam com iluminação e texturas corretas (`25–30 FPS`, `0 underruns` de áudio) graças ao novo preset seguro para Mali (`b5e4aab`) e ajustes de profundidade float24 (`4c36c45`). Se a pasta importada anteriormente era de outro título, a v0.6.0 também valida o Title ID (`4E4D083A`/`465307E4`) com mensagem clara. Teste a v0.6.0 e anexe um novo log caso ainda note algo fora do normal em alguma área específica.

**#13 (EN)**
> Dark Souls III (PS4 port runtime integrated in Bonfire) is included in **v0.6.0**: locked **60 FPS** (`960x540 → 1920x1080` temporal GSR2) on Snapdragon 8 Elite / Adreno 830, baked `MALI_LOW` preset for Mali-G615 (`~16 FPS` with `0` audio underruns and clean Quit Game exit leaving zero orphan processes), and experimental Mali Vulkan layer protection against startup `DebugUtils` crashes.

**#14 (PT-BR/EN)**
> Corrigido na v0.6.0 (`acc34d8`): o layout do `TouchControlsView` e da viewport agora se adapta corretamente a janelas livres / Samsung DeX (validado em `1080x1080`), além de restaurar o retorno direto para a tela inicial ao usar o botão Voltar nas Configurações.

### Notas de Release GitHub — Bonfire v0.6.0 (PT-BR)

- **Download:** `Bonfire-v0.6.0.apk` (Android 11+, ARM64, 122 MB, mesma assinatura da v0.4.5 — instala por cima preservando seus saves e arquivos).
- **Novidades principais:**
  - **Dark Souls III integrado no Bonfire:** execução nativa dentro do launcher com aba rápida em tempo real (upscaler GSR 2 / temporal, nitidez, presets por GPU), saída limpa pelo menu lateral sem processos órfãos, perfil **60 FPS** (`960x540 → 1920x1080`) em Snapdragon 8 Elite (Adreno 830) e preset `MALI_LOW` + camada Vulkan dedicada para Mali-G615.
  - **Dark Souls: Prepare to Die Edition (PC) no Android:** recompilação estática + DXVK automático (`2.7.1` / `1.9.2b`), troca automática de controles Menu/Combate, suporte a pacote PT-BR por sobreposição, e correção de vazamento de memória (40–42 FPS no RG Cube Mali-G57, 48–53 FPS no Retroid Pocket 5, 60 FPS no Odin 3 com Turnip).
  - **Resolução Dinâmica (DRS) e 1080p no DS1/DS2 Xbox:** DRS de 50% a 75% (desce dinamicamente para segurar o ritmo de quadros em GPUs mais fracas e sobe quando há folga), ZeroFG 2x/4x com presets e opção 1080p também no DS1.
  - **Correções críticas de estabilidade e UX:** áudio sem engasgos no Mali (`0 underruns` em DS1/DS2/DS3), tradução assíncrona de shaders reduzindo hitches no DS2, validação de Title ID na importação (#7/#9), preset Mali seguro para iluminação/texturas no DS1/DS2 (#5/#11) e correção de viewport/controles em modo DeX e janela livre (#14).

### Destaques para Vídeo de Lançamento (v0.6.0)

- **Odin 3 · DS3 a 1080p60 cravados (`16,7 ms`, `1% 16,8 ms`):** 5 minutos corridos em Cemetery of Ash com estabilidade térmica e memória plana (`241 MB` no processo `:ds3`), saindo pelo menu direto para a fogueira sem órfãos.
- **Trio completo no mesmo app:** alternância DS1 Xbox, DS1 PC (`DXVK 2.7.1`), DS2 Xbox e DS3 dentro da nova capa tripla da Fogueira.
- **DS1 PC portátil a 50+ FPS:** Retroid Pocket 5 rodando Undead Asylum em `48–53 FPS` e RG Cube (`Mali-G57`) em `39–42 FPS`.
- **DRS em tempo real + áudio limpo no Mali:** Mi A3 ajustando resolução dinamicamente em combate/exploração (`75% → 50%`) e Poco X6 Pro rodando DS1/DS2 Xbox com iluminação íntegra e `0 underruns`.
- **Suporte DeX / Janela Livre:** HUD e controles touch se reposicionando sem distorção ao redimensionar a janela.

## Pendências para a próxima versão

- **Aguardando autorização do desenvolvedor:** push da branch `dev/bonfire-0.5`, publicação da tag/release `v0.6.0` no GitHub com `Bonfire-v0.6.0.apk` e postagem das respostas nas issues.
- **#12 (S24 Ultra):** aguardar log e local exato do usuário; investigar em Adreno 750 caso reproduza.
- **DS1 PC em Adreno 830:** disponibilizar/selecionar driver Turnip compatível no pacote do Odin 3 para eliminar a pixelização 3D do driver stock Qualcomm `0.891.7`.
- **DS3 em Mali-G57 (`r40p0`):** hardware/driver atual fica em `10–11 FPS` com artefato de caixa verde-oliva apesar do boot limpo sem `SIGSEGV`.
- **Cache de shaders pré-compilado (seed)** no APK e `present_pre_rotation` (`reports/02` item 7).
