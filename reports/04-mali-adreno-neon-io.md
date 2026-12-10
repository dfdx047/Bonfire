# 04 — Mali, Adreno, ARM64/NEON e I/O

Data: 2026-12-10. Bancada:
- Poco X6 Pro: Mali-G615 r44p1, SoC 1+3+4.
- RG Cube: Mali-G57, SoC 1+3+4.
- Mi A3: Adreno 610 + Turnip R3, 4+4.
- RP5: Adreno 650 + Turnip R2, 1+3+4.
- Odin 3: Adreno 830 + driver Qualcomm, 2+6.

## GPU Mali

O que já existia nos patches do SDK (0001–0214):
- recursos opcionais do Mali (0036, 0037);
- fragment shader vazio para passes só de profundidade (0102);
- vertex shaders que derrubavam o driver (0103);
- fp16 com precisão relaxada (0114);
- 7e3 como B10G11R11 (0159);
- render passes no lugar de dynamic rendering antes do r52;
- `souls_tight_render_area`, área de render restrita ao que o passe escreve;
- `dbz3_discard_full_overwrite`, `DONT_CARE` quando o primeiro draw cobre tudo;
- `skip_overwritten_transfers`.

Nesta etapa:

| Mudança | Commit | Validação |
|---|---|---|
| Preset Mali sem fp16, sem 7e3→R11G11B10 e sem host 2x→1x (issues #5/#11) | `b5e4aab` | Poco, DS2: GPU de 31,3–32,6 ms (preset antigo) para 31,0 ms; tabela completa em `reports/02` item 4 |
| DXVK 1.9.2b como padrão do DS1 PC (o 2.7.1 exige `maintenance5`, que o Mali-G57 não tem) | `5cede4c` | RG Cube: de crash para 40–42 FPS, imagem limpa |
| Fixação da `GPU Commands` nos núcleos grandes em SoCs 1+3+4 | `da34d10` (0212) | Poco: 4-7; Odin 3 e Mi A3 sem mudança |
| Compilação de pipelines com nice 10 | `da34d10` (0212) | Mi A3 com cache frio: neutro (19,6 contra 19,8 FPS) |

O item 8 do ds2-sotfs-recomp (padrões do driver Arm) já estava coberto: o log do Poco mostra "dynamic rendering
desligado (quebrado antes do r52)", e o `souls_tight_render_area` faz o papel do `vulkan_render_area_restrict`.

## Adreno / Turnip (zero regressão)

| Aparelho | Antes | Depois |
|---|---|---|
| Odin 3, DS1 PC | 60 FPS, cpu(work) 11,7 ms | 60 FPS, 11,5 ms (overrides /RTC, `4401928`) |
| RP5, DS1 PC | 48 FPS | 48–49 FPS |
| Mi A3, DS1 PC | 12,8–13,0 FPS | 13,0 FPS |
| Odin 3, DS2 | 60 FPS a 720p | 60 FPS a 720p; 1080p novo a 41 FPS (`88f1beb`) |
| Mi A3, DS2 | 19,6–19,8 FPS (cache frio), ~21 FPS (cache quente) | 20,9–21,0 FPS |

## ARM64 / NEON

- **XMA:** a conversão de quadros e o downmix 5.1→estéreo já eram NEON (0150).
- **Texturas BC sem suporte do driver:** o texture cache cai nos shaders de descompressão em compute do Xenia
  (`texture_cache.cpp:4091`, testável com `vulkan_mask_features=textureCompressionBC`). Correção (2026-12-10,
  reports/11): os Mali da bancada (G615 r44p1, G57 r40p0) **não** expõem BC (`textureCompressionBC=0`, BC1–BC7 sem
  features); DS1/DS2 rodam neles por causa desse fallback do Xenia. Não há conversão BC→ASTC: os patches 0049/0050 com NEON e ASTC são do projeto renut (`patches/renut/`) e não
  se aplicam a este SDK.
- **NEON no SDK:** só no XMA e no `memory.cpp` (cópias com troca de endianness).
- **DS1 PC:** o perfil no Mi A3 é plano. A rotina mais quente (`_RTC_CheckStackVars`, 3%) virou nativa
  (`4401928`), e as seguintes ficam entre 1 e 2,4% cada (`sub_00593E40`, `sub_00416100`). Ainda não há um ponto
  quente vetorizável que valha a pena. O custo está espalhado pelo código recompilado (carga e flush de contexto).
- **CRT do DS1 PC:** as funções de string e memória mais chamadas já eram nativas (`ds1_overrides.cpp`).

## I/O

- **Arquivos soltos** (`HostPathFile`): `pread` direto (`filesystem_posix.cpp:205`), uma syscall por leitura,
  sem seek nem lock.
- **ISO** (`DiscImageFile`): `mmap` do arquivo inteiro; a leitura é uma cópia da página mapeada.
- Não houve mudança, porque os dois caminhos já são os mais baratos para o padrão do jogo (leituras grandes de
  BDT/BHD). O stutter de carga das issues vem da tradução de shaders (P6) e dos draws pulados (P2, `50e4e1f`), não
  do I/O.

## Pendente

- RG Cube no DS1 (360) e no DS2: o aparelho só tem o DS1 PC. Falta copiar os dados para validar o preset novo num
  Mali mais fraco.
- Itens 5 e 6 do `reports/02` (tradução assíncrona de shaders e cache de shaders pré-compilado), que atacam o P6.
