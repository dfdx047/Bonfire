# 05 — Resoluções (1080p), resolução dinâmica (DRS) e ZeroFG

Data: 2026-12-10.

## 1080p

| Jogo | Estado | Como |
|---|---|---|
| DS1 PC | Já existia | `pc_width`/`pc_height` (800x450 até 4K). O jogo é PC e aceita qualquer resolução |
| **DS2** | **Feito (`88f1beb`)** | O próprio jogo desenha em 960x540 (`ds2_render_height=540`, hook portado do ds2-sotfs-recomp) e o Xenos multiplica por 2: 1920x1080 no host |
| **DS1 (360)** | **Feito (`7587f4a`)** | `src/ds1_render_size.cpp`: saída 1280x720 → 960x540 (descrição em r4+88 de `sub_8221BBA0`), cena 1024x720 → 768x540 (bloco `.data` 0x830E5BB4..BD0 e cópias em 0x831DC290) e o alvo fixo de 1280x720 de `sub_827D5B10`. Escala 2x: 1920x1080 |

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
- **DS1 a 1080p (Odin 3):** avisos do início, título, lista de saves e jogo inteiros e nítidos, HUD no lugar, sem
  erro Vulkan. O retângulo {0,0,1280,720} do construtor do renderer (`sub_826FCCC8`) é o espaço virtual do 2D e
  fica como está. Não conferido: o filme de abertura de Novo Jogo (o player, `sub_82238EB0`, segue em 1280x720).
- **Abaixo de 720p, o hook não compensa.** No Mi A3, com o jogo em 640x360 e percent 100, a GPU gastou 49,5 ms
  por quadro, contra 46,2 ms com 720p a percent 50. O desenho cai, mas os resolves quase dobram (21,8 contra
  12,7 ms). Além disso, aparecem artefatos de coluna. Por isso 360p e 540p continuam pelo percent.

## DRS (resolução dinâmica) — feito (`3b5f25c`, patch 0216)

Opção **Resolução dinâmica** em Gráficos (DS1 e DS2 Xbox), com 540p ou 720p escolhido. Liga
`souls_drs_min_percent = 50`.

- **Como funciona:** o jogo começa no modo abaixo de 1x (render targets em 1x, desenho no canto superior esquerdo,
  como o `draw_resolution_percent`). Ao fim de cada swap, um controlador escolhe o percentual pelo tempo de GPU por
  quadro (média móvel dos timestamps):
  - **Alvo:** o FPS escolhido (30 ou 60). Com ZeroFG, o FPS base, antes da geração.
  - **Orçamento:** 90% do quadro, ou 75% com FrameGen, porque o presenter também usa GPU entre os quadros do jogo.
  - **Desce** um degrau quando o tempo não cabe. **Sobe** só quando o degrau maior cabe em 80% do orçamento, e só
    5 s depois de uma descida (histerese).
- **O que deixou o percentual mudar em tempo real:**
  - O fator 100/percent do param gen virou constante de sistema (`host_to_guest_pixel_scale`), no lugar da constante
    SPIR-V.
  - A chave de textura guarda o percentual com que os dados foram resolvidos (por página de 4 KB), e os tamanhos vêm
    dela.
  - A chave do shader de transferência ganhou `no_half_swap`.
  - Os RTs de cor são zerados a cada troca.
- **Degraus:** 50, 55, 70, 75, 90, 95 e 100%. Uma varredura de 5 em 5% no Odin 3 (DS2) deu uma linha de brilho no
  rodapé do bloom a 60, 65, 80 e 85%. O defeito é do percentual: o DRS a 50% saiu idêntico, pixel a pixel, ao 50%
  fixo. Por isso esses quatro ficam de fora. O launcher sempre usou só 50/75/100.

| Medida (altura da faixa no rodapé) | 50 | 55 | 60 | 65 | 70 | 75 | 80 | 85 | 90 | 95 | 100 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| DS2, Odin 3 | 8 | 6 | 80 | 18 | 9 | 8 | 62–84 | 84 | 7 | 7 | 9 |

- **Validação (Odin 3, DS2):**
  - A 720p/60 com DRS, fica em 100% e 60 FPS.
  - Com orçamento forçado (`souls_drs_budget_ms`), desce 100→95→90→75→70→55→50 sem erro Vulkan.
  - Com ZeroFG 2x a 30 FPS, troca de degrau com 0 falhas de interpolação e 59,2 FPS apresentados.
  - Ligado e parado em 100%, fica igual ao nativo.
- **Limites:**
  - Só com escala 1x, então o teto é 720p. O 1080p é escala 2x, que o Vulkan não troca em jogo.
  - Não funciona com DLSS/FSR de cena.
  - Sem timestamps de GPU, o DRS fica parado e avisa no log.
  - Não testado num aparelho que realmente precise descer (Mi A3: pedir antes de usar).
- **Teste:** `souls_drs_test_sweep_s = N` varre de 5 em 5% a cada N segundos, sem olhar a GPU.
- **DS1 PC (DXVK):** não tem DRS. Mudar a resolução exige reset do device D3D9 pelo jogo. O caminho seria um
  viewport dinâmico no DXVK.

## ZeroFG — multiplicador e presets feitos (`da30901`, patch 0215)

**Presets** (Gráficos e menu lateral do jogo):

| Preset | Modo | Altura do fluxo | Reserva (Vulkan < 1.3) |
|---|---|---:|---:|
| Performance | `reallyzero` | 720 | 1 |
| Equilibrado | `reallyzero` | 1080 | 1 |
| Qualidade | `zero` | 1080 | 2 |

Tomls antigos (`reallyzero`/`zero`) carregam como Equilibrado/Qualidade.

**Multiplicador 2x/4x** (`souls_zerofg_multiplier`):
- **Por que não há 3x:** os dois motores do ZeroFG v1.1.0 só interpolam no meio. `Interpolate` com fase ≠ 0,5
  devolve `kUnsupported` (status 2), testado no Odin 3.
- **Como o 4x funciona:** encadeia meios: M = meio(A,B), Q1 = meio(A,M), Q3 = meio(M,B). O presenter gera três
  quadros por quadro do jogo, com ritmo de um quarto. O cache de pirâmides usa contextos de quadro separados.
- **Valores:** 3 no toml vira 4. Sem uma tela de pelo menos 3,6x o FPS do jogo, volta a 2x sozinho. O launcher pede
  ao Android base x4 Hz quando a tela tem.
- **Odin 3 (120 Hz), DS2 a 30 FPS:**
  - 4x: 118,6 FPS apresentados, cerca de 3 gerados por quadro, 0 falhas, ~6 ms de GPU por gerado.
  - 2x: 59,2 FPS.
  - Giro de câmera com 6 capturas em cada modo, sem artefato novo.
- **DS1 PC:** o FrameGen é o FI do DXVK (`DXVK_FI`, liga/desliga). Também gera só o ponto médio, então o
  multiplicador e os presets do ZeroFG não se aplicam. A tela do PC não os mostra.
- **DS3:** é um app externo (`com.ds3recomp.android`) sem fonte compilável aqui. ZeroFG e DRS no DS3 ficam fora de
  alcance deste repositório.
