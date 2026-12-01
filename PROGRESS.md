# PROGRESS — DarkSoulsAndroid (trabalho autônomo)

> Memória do trabalho autônomo. Se a sessão reiniciar, continuar a partir daqui.

## Relatório (estado em 2026-12-01 07:55, sessão interrompida a pedido do Vinícius)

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
