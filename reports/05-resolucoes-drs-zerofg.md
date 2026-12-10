# 05 — Resoluções (1080p), resolução dinâmica (DRS) e ZeroFG

Data: 2026-12-10.

## 1080p

| Jogo | Estado | Como |
|---|---|---|
| DS1 PC | Já existia | `pc_width`/`pc_height` (800x450 até 4K). O jogo é PC e aceita qualquer resolução |
| **DS2** | **Feito (`88f1beb`)** | O próprio jogo desenha em 960x540 (`ds2_render_height=540`, hook portado do ds2-sotfs-recomp) e o Xenos multiplica por 2: 1920x1080 no host |
| DS1 (360) | Não | O Xenos só multiplica 720p por inteiros, e o `draw_resolution_percent` só vale com scale 1. Falta achar as funções de tamanho de tela do DS1, como foi feito no DS2 |

DS2 no Odin 3 (Adreno 830, driver Qualcomm), no ponto de spawn do save:

| Resolução | FPS | GPU por quadro | Desenho | Resolves |
|---|---:|---:|---:|---:|
| 720p | 60 (limite) | 5,7 ms | 3,9 ms | 1,3 ms |
| **1080p** (novo) | **41** | **24,2 ms** | 6,5 ms | 8,4 ms |
| 1440p | 25,7 | 38,5 ms | 10,3 ms | 13,3 ms |

- O 1080p custa 37% menos GPU que o 1440p. A imagem está limpa, e o HUD é montado pelo próprio jogo.
- A linha clara vertical perto da borda direita (x ≈ 1858) já aparece em 720p e 1440p. Não vem do hook.
- Na tela Gráficos, o 1080p só aparece na aba DS2. A ida e volta 720p ↔ 1080p grava e lê `ds2_render_height`
  certo.
- **Abaixo de 720p, o hook não compensa.** No Mi A3, com o jogo em 640x360 e percent 100, a GPU gastou 49,5 ms
  por quadro, contra 46,2 ms com 720p a percent 50. O desenho cai, mas os resolves quase dobram (21,8 contra
  12,7 ms). Além disso, aparecem artefatos de coluna. Por isso 360p e 540p continuam pelo percent.

## DRS (resolução dinâmica)

Ainda não implementado. Os bloqueios técnicos são:

- **Xbox (DS1 e DS2):**
  - O `draw_resolution_percent` e o `draw_resolution_scale` só valem no boot no Vulkan: os caches de render
    target e de textura são criados uma vez com essa escala.
  - O `ds2_render_height` também só vale no boot, porque o jogo aloca os alvos na init do renderer.
  - Um DRS de verdade exige refazer o render target cache com escala variável dentro do EDRAM, ou um viewport
    reduzido com upscale no present. O segundo caminho é o viável: desenhar numa fração do alvo e ampliar no
    present, como o FSR já faz.
- **DS1 PC (DXVK):** mudar a resolução exige reset do device D3D9 pelo jogo. O caminho viável também é um viewport
  dinâmico no DXVK.
- **ZeroFG:** pelo plano, o DRS deve mirar o FPS base (30). Com isso, o controlador fica no presenter, que já mede o
  tempo de GPU (`dbz3_perf_logging`, `gpu_ms`).

## ZeroFG

O que já existe:
- Modos `reallyzero` (rápido) e `zero` (qualidade), aplicando 30→60 e 60→120.
- Fallback por compute em Vulkan < 1.3 (`dbz3_frame_interpolation_quality` 0–2).
- Limite de altura de trabalho em `souls_zerofg_max_height`.

Multiplicador 3x: ainda não. A API do ZeroFG aceita `phase` (`Interpolate(..., 0.5f, ...)` em
`vulkan_presenter.cpp:3388`), então gerar 1/3 e 2/3 é possível. Mas o presenter apresenta um quadro gerado por quadro
real (`Dbz3PaintMode::kGenerated`), com ritmo de meio quadro. O 3x exige:
- dois quadros gerados por quadro real;
- ritmo de um terço;
- uma tela que encaixe, por exemplo 30→90 ou 40→120.

É o caminho de present mais sensível do app. Fica como próximo passo, com A/B de ritmo em 120 Hz.
