# 10 — DS2: otimização (sprint v0.6.0)

Data: 2026-12-10 · Branch `dev/bonfire-0.5` · Referência: `external/refs/ds2-sotfs-recomp` (GPL-3.0).

## Metas da sprint e onde cada aparelho está

| Aparelho | Meta | Base (v0.6.0) | Limite medido |
|---|---|---|---|
| Mi A3 (Adreno 610 + Turnip R3) | ≥ 30 FPS | 20,5 FPS a 640x360 (50% de 720p) | GPU: 47 ms por quadro (desenho 29,9; resolve 12,7; transfer 1,9; texturas 2,1) |
| Poco X6 Pro (Mali-G615) | 720p a 60 FPS | 28,1–28,3 FPS a 960x544 (75%), teto 30 | GPU: 29–32 ms por quadro (desenho 23,2; resolve 4,3) |
| RG Cube (Mali-G57) | ≥ 30 FPS | sem DS2 no aparelho | — |

Medição: `build/lab/ds2_ab5.sh` (save no spawn de Things Betwixt; 60 s no mundo; linhas `dbz3: perf` a cada
~2 s). A CPU do processo vem do `top` (soma das threads, % de um núcleo).

## Itens da lista da sprint

| Item | Estado | Resultado |
|---|---|---|
| `vulkan_shader_xenos_multiply=false` | Já coberto | O nosso `spirv_ps/vs_relaxed_math = 9` já desliga a mesma emulação (e relaxa min/max). |
| `ds2_gpu_wait` (espera da GPU dorme em vez de girar) | Portado (`src/ds2_gpu_wait.cpp` + patch 0217) | Ver tabela A/B |
| `kernel_object_table_own_lock` | Portado (patch 0217) | Ver tabela A/B |
| MSR por thread (`ds2_msr_per_thread`) | Já existe aqui como `swordman_ppc_global_lock` | Ver tabela A/B |
| Tradução de shaders assíncrona (#10, itens 5) | Portado (patch 0217) | Ver seção própria |
| `gpu_redirect_msaa_depth_clears` | Não portado | As transferências custam 1,0–1,9 ms por quadro aqui (o `vulkan_depth_4x_as_1x` já evita a maior parte); ganho máximo menor que o ruído das metas |
| zlib nativo | Não portado | O DS2 descomprime no carregamento; não aparece no tempo de quadro |
| `present_pre_rotation` | Não portado | Ver seção própria |
| ADPF / hints térmicos | Não portado | No `ds2-sotfs-recomp` são experimentos desligados por padrão (`DS2_ADPF`, `DS2_UCLAMP_MIN`) |

## A/B das mudanças de CPU (commit `6326ad0`, patch 0217)

Espera da GPU dormindo (`ds2_gpu_wait_sleep`), trava própria da tabela de objetos
(`kernel_object_table_own_lock`) e, só no teste, `swordman_ppc_global_lock = false`.

| Aparelho | Base | Novo | Leitura |
|---|---|---|---|
| Mi A3 | 19,3 FPS, GPU 50,3 ms, CPU 195–201% | 20,2 FPS, GPU 48,0 ms, CPU 176–181% | −20 pontos de CPU; o limite continua sendo a GPU |
| Poco X6 Pro | 28,1–28,3 FPS, GPU 29,8–30,2 ms, CPU 249–255% | 27,9 FPS, GPU 29,3 ms, CPU 250–254% | neutro (limite na GPU) |
| Odin 3 (driver Qualcomm) | 60 FPS | 60 FPS, max_frame 18 ms | sem regressão |

A trava global do MSR fica **ligada** por padrão, como no `ds2-sotfs-recomp` (`ds2_msr_per_thread = false`): o
ganho medido vem junto com as outras duas mudanças e o risco (corrida no código do jogo) não compensa sem um teste
longo dedicado.

## Tradução de shaders assíncrona (patch 0217)

Os shaders novos passam a ser traduzidos para SPIR-V nas threads de criação de pipeline (um segundo tradutor, mesma
configuração, sob mutex). O draw cujo shader ainda não foi traduzido é pulado, como já acontecia com o pipeline
pendente.

Poco X6 Pro, cache de shaders apagado antes de cada rodada, sessão inteira do boot ao fim da medição
(linhas `dbz3: tiron`):

| | Síncrona | Assíncrona |
|---|---|---|
| Quadros > 55 ms | 146 (10,4 s somados) | 112 (7,8 s) |
| Quadros > 100 ms | 5 | 5 |
| Pior quadro | **915 ms** | **346 ms** |
| Tempo de tradução na thread da GPU | 255 ms | 0 ms |
| FPS estável no mundo | 28,3 | 28,7 |

Imagem limpa nas duas. Os travamentos que sobram vêm de carregamento de área (sem contadores de shader ou pipeline
nas linhas).

## Resolve sem escrever memória no Turnip a6xx (`swordman_skip_memory_turnip`)

No Mi A3 o resolve custava 12,7 ms por quadro porque, no Turnip, o resolve sempre grava a memória do guest. A opção
foi desligada na 0.4.5 por `VK_ERROR_DEVICE_LOST` no Turnip de Adreno 7xx/8xx; agora liga só no a6xx.

| Mi A3, mundo (DS2, 640x360) | Desligado | Ligado |
|---|---|---|
| FPS | 20,2 | **23,2** (60 s) / **24,4** (10 min, mínimo 23,2) |
| GPU por quadro | 48,0 ms | 41,5 ms / 39,5 ms |
| Resolve | 11,8 ms | 5,2 ms |
| Erros em 10 min | — | 0 (`DEVICE_LOST`, SIGSEGV, abort), processo vivo, imagem limpa |

## DRS no Mi A3

Com `draw_resolution_percent = 75` e `souls_drs_min_percent = 50` (orçamento de 30 ms para 30 FPS), o DRS desceu
sozinho pelo tempo real de GPU: 75% → 70% → 55% → 50% (640x360), imagem limpa, 23,7 FPS no fim. Para subir ele
precisa de folga e o Mi A3 não tem (a 50% a GPU gasta ~40 ms). A subida foi conferida com a varredura de teste
(`souls_drs_test_sweep_s = 4`): 75 → 50 → 75 → 55 em passos de 5%, sem erro Vulkan e com a imagem limpa.

## Resultado contra as metas

| Aparelho | Meta | Antes da sprint | Agora | Situação |
|---|---|---|---|---|
| Mi A3 | ≥ 30 FPS | 20,2 FPS (DS2), 24 FPS (DS1 Xbox) | **24,4 FPS** (DS2, 10 min), **28,6 FPS** (DS1 Xbox) | Não atingida no DS2: a GPU (Adreno 610) gasta 39,5 ms por quadro a 640x360 |
| Poco X6 Pro | 720p60 ou o máximo estável | ~28 FPS a 960x544 | 28,7 FPS, travadas de shader 915 → 346 ms | 60 FPS a 720p não cabe: a GPU gasta ~30 ms por quadro a 75% |
| RG Cube | ≥ 30 FPS | — | — | Bloqueado: 4,2 GB livres, o DS2 ocupa 6,6 GB |
| Odin 3 | sem regressão | 60 FPS | 60 FPS | OK |
