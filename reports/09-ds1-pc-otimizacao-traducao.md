# 09 — DS1 PC: controles, tradução, DXVK automático e estabilidade (sprint v0.6.0)

Data: 2026-12-10 · Branch `dev/bonfire-0.5` · Frente 2 da sprint.

## Resumo

| Item da sprint | Estado | Commit |
|---|---|---|
| Troca automática MENU/COMBATE no overlay (igual ao Xbox) | Feito e validado no RP5 | `3e05808` |
| Tradução PT-BR | Mecanismo pronto e validado com pacote de teste; **não existe pacote PT-BR do PTDE** para distribuir | `3e05808` |
| DXVK 1.9.2b / 2.7.1 escolhido pelo driver | Feito e validado em 4 aparelhos | `a3336f1` |
| Logs `[DFD-*]` sempre ligados | Só com `DFD_LOG_LEVEL >= 2` (o modo de depuração liga) | DFDRecomp `2a3b04f` |
| Vazamento de memória (achado no teste longo) | Corrigido | `18549f9` |
| Opções gráficas do launcher chegam ao jogo | Validado (resolução, limite de FPS, antialiasing) | — |
| Estabilidade longa | RG Cube 30 min sem crash (antes e depois da correção) | — |
| Otimização de CPU/GPU dos pontos quentes | Só a correção do vazamento; os ganhos de FPS vêm do DXVK 2.7.1 no Adreno | — |

## Troca automática do overlay

`pc/runtime/ds1_game_state.cpp` lê o estado do jogo direto no `DARKSOULS.exe` com `process_vm_readv` (sem risco de
SIGSEGV se uma página sumir). Os endereços vieram das funções ESD que o EXE registra por nome:

| Dado | PC | Função de origem |
|---|---|---|
| WorldChrMan | `*(0x0137D644)` | `IsLivePlayer` (`sub_00D60F50`) |
| PlayerIns / HP | `+0x3C` / `+0x2D4` | `GetHp` (`sub_00D5FA80`) |
| MenuMan e máscara do menu | `*(0x013786D0)` | `IsShowMenu` → `sub_00C2ABE0` |
| Fogueira | `[MenuMan+0x210] == 1` | `IsShow_CampMenu` |
| Cutscene | `*(0x01378490)`, id em `+0xE4` | `RequestRemo` |

Combate = HP > 0, sem cutscene, máscara do menu 0 e fora da fogueira. Com `DS1_PC_DEBUG=1` cada transição sai como
`[DS1-STATE]`.

Validação no RP5: título em A·MENU; ao entrar no mundo 0→1 e o overlay vai para A·COMB (layout de combate); START
abre o menu → máscara `0x40` → A·MENU; B fecha → A·COMB. 47 FPS no mundo.

## Tradução PT-BR por sobreposição

O PTDE guarda os dados em `dvdbnd*.bdt` (indexados pelo `.bhd5`); não há pasta solta para sobrepor como no Xbox.
`pc/runtime/ds1_ptbr_overlay.cpp`, ligado por `DS1_PC_PTBR=1` (cartão "Tradução e dublagem PT-BR" do launcher):

- cada arquivo do pacote (ex.: `msg/ENGLISH/menu.msgbnd.dcx`) tem o hash calculado; a entrada no `.bhd5` passa a
  apontar para um offset virtual depois do fim do `.bdt`, com o tamanho novo;
- `ReadFile`, `SetFilePointer` e `GetFileInformationByHandle` compõem os bytes (parte real, padding, arquivo do
  pacote). Nada é gravado nos arquivos do jogo;
- arquivos sem `.dcx` são comprimidos em DCX na carga.

O idioma do PTDE é ENGLISH (o HLE devolve LangID 0x0409), então os textos são `msg/ENGLISH/*.msgbnd.dcx`.

Auditoria: faixa do guest checada, offsets de 64 bits (OVERLAPPED, `SetFilePointer` com parte alta), leituras
parciais e que atravessam o fim real, arquivo maior que o original, maiúsculas/minúsculas, descritores fechados a
cada leitura. Teste de host com ASan/UBSan sobre os `dvdbnd` reais, sem erros.

Validação no RP5 com o pacote de teste (`pc/tools/ds1_bdt_extract.py make-ptbr-test`, id 130001 "NEW GAME" →
"Começar"): log `1 arquivo(s), 2 entrada(s) corrigida(s)`; o título mostra **"Começar"** com o ç desenhado (a fonte
tem o glifo); "LOAD GAME" e o resto intactos.

**Limite:** não existe tradução PT-BR do PTDE (nem nos aparelhos, nem nos downloads, nem publicada pela comunidade
que eu tenha achado); o PTDE não tem português. O mecanismo está pronto para quando um pacote existir; a ferramenta
`ds1_bdt_extract.py` extrai e despeja os FMG para quem for traduzir.

## DXVK automático

O APK leva os dois DXVK. Antes de abrir o DXVK, o runtime cria uma instância Vulkan de teste com o driver em uso e
escolhe o 2.7.1 só com Vulkan 1.3 + `VK_KHR_maintenance5` e GPU que não seja Adreno 6xx de entrada.
`DS1_PC_DXVK=1|2` força uma versão.

| Aparelho | Driver | Escolha | FPS no mundo |
|---|---|---|---|
| RP5 (Adreno 650) | Turnip, Vulkan 1.3, maintenance5 | 2.7.1 | **52,5** (1.9.2b: 47,4) |
| Odin 3 (Adreno 830) | Qualcomm, Vulkan 1.4, maintenance5 | 2.7.1 | 60 (imagem corrompida: problema conhecido do driver Qualcomm, as duas versões corrompem; com Turnip fica limpa) |
| Mi A3 (Adreno 610) | Turnip, Vulkan 1.3, maintenance5 | 1.9.2b (exceção do 6xx de entrada: o 2.7.1 perdia 20%) | — |
| RG Cube (Mali-G57) | Mali, sem maintenance5 | 1.9.2b | 41 |

APK: +4,1 MB.

## Vazamento de memória

O teste de 30 min no RG Cube mostrou o processo crescendo ~7 MB/min (2,73 → 2,95 GB). No RP5, ~9 MB/min de heap
nativo parado no mundo. Causa: `GetSurfaceLevel`, `GetCubeMapSurface`, `GetBackBuffer`, `GetRenderTarget` e
`GetDepthStencilSurface` criavam um wrapper COM do guest por chamada (~22 mil por minuto) e nenhum era apagado.

Correção: um wrapper por objeto do host nos getters, o `Release` que zera a contagem apaga o wrapper e devolve a
memória do guest. A linha `[DS1-PERF]` ganhou `objs=`.

| RP5, parado no mundo | Antes | Depois |
|---|---|---|
| Wrappers vivos | +22 mil/min | 3.881 fixo |
| Heap nativo | +9 MB/min | 293,8 MB estável (6 min) |
| FPS | 52,6 | 52,7 |

## Opções gráficas

No RP5, com 960x540, limite de 30 FPS e antialiasing ligado no launcher: o jogo roda a 30,0 FPS, o log mostra
`[DS1-CFG] 960x540 … fps_cap=30` e o `DarkSouls.ini` fica sincronizado (`Width = 960`, `Height = 540`,
`Antialiasing = 1`).

## Estabilidade

RG Cube, 30 min no mundo com giro de câmera a cada minuto (`build/lab/ds1pc_stability.sh`):

| Minuto | 1 | 10 | 20 | 30 |
|---|---|---|---|---|
| FPS | 41,7 | 42,2 | — | 39,7 |
| Processo | mesmo PID do início ao fim, 0 linhas de erro fatal no log |

Rodada depois da correção do vazamento (giro de câmera mais amplo: 8,4 a 18,8 mil draws por segundo, o FPS acompanha
a cena; com ~9,3 mil draws, 41 FPS como na primeira rodada):

| | Antes da correção | Depois |
|---|---|---|
| Memória do processo (RSS) | 2,73 → 2,95 GB, subindo ~7 MB/min até o fim | 2,71 → 2,89 GB nos 4 primeiros minutos (áreas novas), depois **2,89–2,90 GB** até o minuto 30 |
| Crash / erro fatal | nenhum | nenhum (mesmo PID do início ao fim) |

## O que ficou de fora

- Otimização de CPU/GPU dos pontos quentes além do vazamento: o DS1 PC já fica em 41–60 FPS nos aparelhos medidos,
  exceto o Mi A3 (limite de GPU, ~13 FPS no 1.9.2b).
- Estabilidade longa no Mi A3 e no Odin 3 (o RP5 e o RG Cube foram os medidos).
- Pacote PT-BR real (não existe).
