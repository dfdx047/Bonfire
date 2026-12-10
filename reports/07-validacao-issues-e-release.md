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

- `swordman_skip_memory_turnip` liga em todo a6xx com Turnip. Só o Adreno 610 foi testado (DS1 e DS2). O RP5
  (Adreno 650) não tem DS1 Xbox nem DS2 instalados.
- No Odin 3 com o driver Qualcomm, o DS1 PC continua com a imagem corrompida. Problema conhecido; com Turnip fica limpa.

## Pendências para a próxima versão

- **Aguardando autorização:** push da branch `dev/bonfire-0.5`, release v0.6.0 no GitHub com o APK (chega aos
  usuários pelo atualizador automático) e as respostas de #7, #9 e #10 (textos acima).

- #10: cache de shaders pré-compilado/semente (item 6); a tradução assíncrona (item 5) entrou na sprint.
- #12: pedir log e local ao autor; testar num Adreno 750.
- DRS acima de 720p (a descida real foi conferida no Mi A3 na sprint).
- DS3 embutido (`reports/08`): resolução da cena e patches de desempenho, depois a `Ds3GameActivity`.
- Mi A3 DS2 ≥ 30 FPS: o limite é a GPU (39,5 ms por quadro a 640x360).
- DS1 1080p: conferir o filme de abertura de Novo Jogo (`sub_82238EB0`).
- `present_pre_rotation` (reports/02, item 7).
- DFDRecomp x64: codegen e runtime (reports/06).
