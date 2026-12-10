# 02 — DS2 SotFS (Xbox 360): o que portar do ds2-sotfs-recomp

Data: 2026-12-09 · Referência: `external/refs/ds2-sotfs-recomp` (GPL-3.0, @7af1c92) · Bonfire agora é GPL-3.0 (`8002fd4`).

## Compatibilidade

- O XEX deles é o mesmo que o nosso (`Default.xex` v0.0.0.22, título 465307E4).
  - 45 dos 48 endereços do nosso `ds2_overrides.toml` aparecem nos TOMLs deles.
  - As 33 funções que eles fazem hook existem no nosso `ds2_funcs.h`.
  - Os hooks de jogo deles funcionam nos nossos endereços.
- O SDK deles é ReXGlue v0.10.0 (commit `c94f5ebd`). O nosso parte de `f5337cd`, a 2 commits de distância.
  - Os patches deles mexem em `command_processor.cpp`, `pipeline_cache.cpp` e `render_target_cache.cpp`, que os nossos 0150–0210 também alteram. Haverá conflitos manuais.
- A nossa cola de jogo do DS2 (`src/ds2_main.cpp`) não tem hooks. Tudo o que eles fazem em `app/src` é novo para nós.

## Top 10 (prioridade)

| # | Item | Origem (deles) | Temos? | Tam. | Risco Adreno | Issue |
|---|---|---|---|---|---|---|
| 1 | Bias de profundidade float24 absoluto (shadow acne, sombras piscando, z-fighting de decal) | `command_processor.cpp:222,5954-5997,8688` | **Sim (0211, `4c36c45`)** | S-M | Baixo (cvar) | #11 |
| 2 | oDepth float24 na faixa [0, 0.5] do host (partículas suaves e brilho de itens somem sem isso) | `spirv_translator_rb.cpp:25,1413` | **Sim (0211, `4c36c45`)** | S | Baixo (invalida o cache de shaders) | #11, #5 |
| 3 | Ritmo dos callbacks de áudio (5,33 ms, sem "estática metálica" do FMOD) + `audio_thread_nice` + prioridade do mixer FMOD | `audio_system.cpp:86-105,198`; `ds2_audio_threads.cpp` | **Sim (0213)**, marca 8 em vez de 6 | S-M | Baixo | #10 |
| 4 | Preset Mali sem fp16, sem 7e3→R11G11B10, sem 2x→1x e 4x→2x (eles desenham certo no Mali assim) | `render_target_cache.cpp:104`; `RuntimeActivity.java:389` | **Sim**: fp16, 7e3 e host 2x→1x desligados no Mali; 4x→2x mantido (vale também para Adreno) | S | Nenhum | #5, #11 |
| 5 | Tradução de shader nas threads de criação + skip async sem pixel shader | `pipeline_cache.cpp:92-104` | Parcial | M | Médio | #5, #10 |
| 6 | Cache de shaders "seed" no APK + pré-compilação no título | `tools/android/build_release_apk.sh` | Não | M-L | Baixo | #5, #10 |
| 7 | `present_pre_rotation` (sem rotação do SurfaceFlinger: 41→58,5 fps no Thor) | `vulkan_presenter.cpp:209-221,1322` | Não | M | Baixo-médio | — |
| 8 | Defaults do driver Arm: render passes + `vulkan_render_area_restrict` | `command_processor.cpp:400-433,1251` | **Já coberto**: o SDK desliga o dynamic rendering no Mali antes do r52, e `souls_tight_render_area` restringe a área | S | Nenhum | #5 |
| 9 | Estado de compute fora do render pass (Turnip no Adreno 6xx: cores e faixas pretas) | `command_processor.cpp:87,5146` | **Sim (0211, `4c36c45`)** | S | É um ganho | — |
| 10 | Resolução interna do jogo (540p/432p por hooks): é assim que o Mali-G615 chega a 30 fps | `app/src/ds2_render_size.cpp` | Não | M | Baixo | #5 |

Outros itens:
- **Desempenho:** transfers de EDRAM (`gpu_redirect_msaa_depth_clears` e afins); `ds2_gpu_wait` (troca spin por sleep); zlib nativo; `kernel_object_table_own_lock`; `vulkan_shader_xenos_multiply=false` (+11%).
- **Mali antigo e PowerVR:** fallback de gamma em 8 bits quando falta unorm16.
- **Recursos:** HUD na segunda tela, correção da durabilidade dobrada do SotFS, FXAA só na cena 3D, limite de 30/40/60 fps.

## Ordem de execução

1. ~~**Item 4**~~: feito. A/B no Poco X6 Pro (Mali-G615 r44p1), DS2 no spawn do save, 75% de 720p, GPU por
   quadro (`dbz3_perf_logging`):

   | Config | GPU (ms) | Desenho | Resolves |
   |---|---:|---:|---:|
   | preset antigo (3 rodadas) | 31,3 / 32,4 / 32,6 | 22,2–23,2 | 4,0–4,3 |
   | sem fp16 | 32,6 | 23,3 | 4,2 |
   | sem 7e3→R11G11B10 | 32,2 | 23,0 | 4,3 |
   | sem host 2x→1x | 32,3 | 23,0 | 4,3 |
   | sem 4x→2x | 32,7 | 23,3 | 4,4 |
   | as quatro desligadas | 32,4 | 23,0 | 4,3 |
   | as quatro + `vulkan_dynamic_rendering=false` | 32,2 | 22,9 | 4,3 |
   | **preset novo (APK, regravado pelo app)** | **31,0** | 23,3 | 3,3 |

   - Nenhuma das quatro opções muda o desempenho além do ruído, e elas são a fonte provável da perda de alpha e
     do banding (P5).
   - O preset novo desliga fp16, 7e3 e host 2x→1x no Mali e mantém os dois últimos nos Adreno < 640.
   - O `GameActivity` regrava as chaves ao abrir o jogo, então quem já tem configuração recebe os valores novos.
   - A mudança de cor entre as capturas é a iluminação da cena; ela também aparece entre rodadas com o preset
     antigo.
2. ~~**Itens 1, 2 e 9**~~: feito no patch 0211 (`4c36c45`). A/B no ponto de partida no Odin 3 (Qualcomm) e no Mi A3
   (Turnip R3): sem regressão, 60 FPS no Odin 3. Falta conferir o ganho numa área com sombras de perto e itens
   brilhando (a cena inicial é noturna e não exercita esses efeitos).
3. ~~**Item 3** (áudio) para a #10~~: feito no patch 0213 + `src/ds2_audio_threads.cpp`. A/B no Poco X6 Pro
   (Mali-G615, a GPU da #10), na tela de título, últimos 30 s de um dump PCM (`audio_dump_s`):

   | Config | Underruns | Blocos repetidos (lag 4 = anel do FMOD) |
   |---|---:|---:|
   | sem ritmo | 0 | 4 (0,16%) |
   | ritmo, marca 6 (padrão deles) | 7 | 37 (1,45%) |
   | ritmo, marca 8 (nosso padrão) | 0 | 4 (0,16%) |
   | marca 8 + 8 processos queimando CPU, `nice` ligado / desligado | 0 / 0 | 0 / 4 |

   - O nosso AAudio de 10 ms (0207) pega ~2 quadros por callback, não 4 como no Thor deles. Com a marca 6, a fila
     ficava em 6 e secava. Com a marca 8 (= `audio_maxqframes`), o ritmo só garante 2 ms entre os callbacks.
   - Falta medir em gameplay pesado: o Poco não tem save do DS2.
4. **Itens 5 e 6** (pipeline/shader): maiores, medir stutter antes e depois.
5. **Itens 7, 8 e 10.**
   - **Item 7, evidência no Mi A3** (painel retrato): o `dumpsys SurfaceFlinger` mostra as duas camadas do jogo como
     `CLIENT` com `ROT_90`. O compositor desenha as duas pela GPU a cada quadro, em vez de mandá-las ao HWC. É
     exatamente o custo que a `present_pre_rotation` deles elimina. O porte é grande (L), não médio: o nosso
     presenter mudou demais (ZeroFG, interpolação de quadros, present assíncrono), e a rotação precisa entrar em
     todos esses caminhos. Adiado.

## Otimizações vindas do gow3 e do tlou (levantamento de 2026-12-10)

Os dois projetos quase não fazem ajuste de plataforma Android: não usam ADPF, Game Mode, APIs térmicas, Swappy, huge
pages nem readahead. O tlou é quase todo a árvore Windows do gow3_pc. O Bonfire já tem fixação de núcleos
(`android_thread_cores=auto`), áudio AAudio MMAP com nice -10, cache de pipelines do driver persistido, FSR/CAS, ZeroFG e
DXVK_FI, e mais workarounds de Mali do que os dois. O que vale portar:

| # | Técnica | Origem | Estado no Bonfire |
|---|---|---|---|
| 1 | Fixação automática também em SoCs 1+3+4 (um só núcleo prime) | achado no levantamento | **Feito no 0212**: Poco, RG Cube e RP5 não fixavam a `GPU_Commands` em nada. Validado no Poco: `GPU Commands` e as 6 `Vulkan Pipeline` em 4-7 (3×996 + 1024) |
| 2 | Threads de compilação de pipeline com prioridade baixa | gow3 `vk_pipeline_cache.cpp:510-542` | **Feito no 0212** (`vulkan_pipeline_creation_nice=10`). No Mi A3, com o cache de shaders frio e 60 s no mundo: 19,6 FPS com nice 0 e 19,8 com nice 10 (neutro); a quantidade de threads (6) não mudou |
| 3 | `SCHED_IDLE` (ou nice 19) para threads especulativas e para o salvamento de cache | gow3 `gow3_threads.h:47-52` | Não |
| 4 | `vulkan_bounded_fence_collection=true` no Turnip (A/B) | gow3 `vk_scheduler.cpp:415-433` | Existe (0145), desligado por padrão |
| 5 | Prioridade maior para a thread de comandos da GPU (Xbox) e para as threads do DXVK (PC) | tlou `gow3_threads.h:38-52` (Windows) | Só a fixação, sem prioridade |
| 6 | Cabeçalho do cache do driver com UUID, versão do driver e checksum, e snapshot a cada 30 s | gow3 `ANDROID_BACHATA_OPTIMIZATIONS.md:34-47` | Parcial (0008) |
| 7 | `TU_KGSL_PWR_CONSTRAINT=max` no Turnip (Mi A3) | gow3 mesa-patches 0006 | Precisa recompilar o Turnip |

ADPF e tratamento térmico existem no `ds2-sotfs-recomp/app/src/android/ds2_sched_hints.cpp` e no patch 0371 do
ds3-recomp: é lá que esses itens devem ser buscados.
