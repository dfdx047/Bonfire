# 00 — Git, bancada ADB, issues e logs (Fase 0)

Data: 2026-12-09 · Branch: `dev/bonfire-0.5` · Base: `main` (0.4.5 publicada)

## 1. Proteção do git

- Todo o trabalho fica na branch `dev/bonfire-0.5`. A `main` não foi tocada.
- Commits granulares desta fase:

| Commit | Conteúdo |
|---|---|
| `1874bfd` | build(ds1-pc): build reproduzível sem caminhos absolutos + flag `-Pds.buildDs1Pc` |
| `457e8de` | fix(ds1-pc): INI preservado, temp path, logs de diagnóstico opcionais, vsync |
| `e4db63f` | fix(issue-#8): toque curto no menu in-game fechava o jogo (ripple em view desanexada) |
| `acb6214` | feat(ds1-pc): launcher do DS1 PC completo (teclado, i18n, INI mesclado, Jogar só com lib) |
| `5d501c8` | fix(ds1-pc): desativar `VK_EXT_full_screen_exclusive` no DXVK Android (crash no Adreno 830) |
| `266d5a4` | feat(ds1-pc): linha `[DS1-PERF]` por segundo e chaves de diagnóstico A/B |
| `ca69ea9` | fix(issue-#7): validar o Title ID do `default.xex` ao importar e no status do jogo |

- Ignorados pelo git: `app/src/main/jniLibs/` (agora gerado em `app/build/generated/ds1pc-jniLibs`), `external/refs/`, `logs/`, `build/`.
- Assinatura: não há `keystore.properties`. O release 0.4.5 e os builds debug usam o mesmo certificado (SHA-256 `1a7325cf…f532`), então `adb install -r` instala por cima e preserva os dados.

## 2. Bancada ADB (estado em 2026-12-09)

| Aparelho | Endereço | SoC / GPU / driver | Livre | Estado |
|---|---|---|---|---|
| AYN Odin 3 | `192.168.1.247:5555` | SD 8 Elite / Adreno 830 / Qualcomm 0.891.7 | 36 GB | Online. DS1 PC instalado (3,3 GB de dados) |
| Retroid Pocket 5 | `192.168.1.89:5555` | SD865 / Adreno 650 (Vulkan 1.1 no sistema) | 5,7 GB | Online. Bonfire de teste + dados do DS1 PC + Turnip R2 ativo |
| Poco X6 Pro (2311DRK48G) | `192.168.1.212:5555` | Dimensity 8300 / Mali-G615 | 49 GB | Online. `INSTALL_FAILED_USER_RESTRICTED`: o HyperOS exige aprovar a instalação via USB **no aparelho** |
| Xiaomi Mi A3 | `192.168.1.136:5555` | SD665 / Adreno 610 (Turnip R3) | — | **Offline.** Persistência `persist.adb.tcp.port 5555` pendente (precisa do aparelho ligado) |
| RG Cube | `RGCUBE13528869` (USB) | Unisoc T820 / Mali-G57 | — | **Offline** |

Alvos de validação do plano: Mi A3 e RG Cube. Os dois estão desconectados, por isso a validação foi feita no Odin 3.

## 3. DS1 PC no Odin 3 (Adreno 830, driver Qualcomm)

- **Crash corrigido (`5d501c8`):** o driver anuncia `VK_EXT_full_screen_exclusive`, mas o ponteiro `vkGetPhysicalDeviceSurfacePresentModes2EXT` vem nulo. Resultado: SIGSEGV `pc=0` em `Presenter::getSupportedPresentModes` ao criar a swapchain.
- Depois do fix: boot → aviso → logos → título → Data List (save "cn") → Undead Asylum. Medido com `[DS1-PERF]`:

| Tela | FPS | cpu(work) | draws/s |
|---|---:|---:|---:|
| Menus | 60,0 | 0,35–0,5 ms | 360–1.525 |
| Data List | 60,0 | 1,05 ms | ~6.100 |
| Undead Asylum 3D | 60,0 | 11,6–13,0 ms | ~29.800 (~500/frame) |

- **Corrupção visual em aberto** (só no driver Qualcomm 0.891 do Adreno 830): buracos e contornos em blocos de tela cortam a geometria. A/B executados:

| Teste | Resultado |
|---|---|
| `dxvk.enableGraphicsPipelineLibrary = False` | Igual |
| `DS1_PC_FORCE_DXT_EMU=1` (sem BCn nativo) | Igual, então não são as texturas DXT |
| `invariantPosition + useD32forD24 + supportDFFormats=False` | Padrão diferente, fundo cinza |
| `d3d9.useD32forD24 = True` só | Muito pior (tela inteira com ruído) |

  - Conclusão: o problema está no tratamento de depth e shadow maps do driver Qualcomm.
  - **Resolvido com Turnip:** no Odin 3, Turnip T30 (`tools/drivers/t30_unpacked`, Mesa 26.3) dá imagem limpa a 60 FPS, `cpu(work)` 11,5–12,5 ms.
  - `b87edef`+1: o DS1 PC avisa usuários Snapdragon com driver do sistema para ativar o Turnip. O driver do Odin 3 voltou ao do sistema depois do teste.

### Retroid Pocket 5 (SD865 / Adreno 650)

- Driver do sistema só tem Vulkan 1.1 (`hardware.vulkan.version=0x401000`). O DXVK 2.7 exige 1.3, então o processo abortava com `DxvkError`.
  - Corrigido em `b87edef`: aviso `pc_err_vulkan13` em vez do crash.
- Com Turnip 27.0.0-R2: imagem limpa, Undead Asylum a **48–49 FPS** com `cpu(work)` ~20,5 ms (limite de CPU).
- **Relançamento rápido:** com `force-stop` e relançamento em menos de 1 s, 1 de 5 boots ficou com tela preta sem nenhum Present (o processo `:game` antigo ainda não tinha morrido). Com 3 s de espera, 5 de 5 boots funcionaram. Investigar se o PcGameActivity deve esperar o processo anterior terminar.
  - 2026-12-10, com o DXVK 1.9.2b (`5cede4c`): 5 de 5 relançamentos em menos de 1 s apresentaram quadros (35 linhas
    `[DS1-PERF]` cada). Não reproduz mais; fica em observação.

## 4. Issues abertas × logs (19 pacotes analisados)

| Issue | Logs | Causa provável | Confiança | Estado |
|---|---|---|---|---|
| #5 Bugs visuais DS1 (Poco X6 Pro) | 164951…090131 | Stutter: GPU no limite + hitches de shader (P6) + pausas de menu nas métricas (P3). Pop-in: P2. Visual: preset Mali com 7e3/fp16/host_2x (P5) | média / baixa (visual) | A testar no Poco (falta aprovar instalação) |
| #7 DS2 pede segundo disco | 203854 | O Disco 2 (FFED2000) foi importado 11 vezes como jogo principal e aceito (P1) | média-alta | **Corrigido em `ca69ea9`, validado no RP5**: XEX com Title ID FFED2000 no slot → "Jogo errado no slot: Title ID FFED2000 (esperado 465307E4)", e o jogo não abre |
| #8 A25 Mali-G68 trava + tela de loading | nenhum do A25 | Toque curto no menu fechava o jogo (`e4db63f`) + parada com menu aberto (P3) | média | Falta validar; pedir log com o menu fechado |
| #9 Launcher reconhece, jogo não abre (moto g56) | dl-072753 | XEX de outro título (4D53082D) → função ausente → encerra (P1) | alta | Coberto por `ca69ea9` (mensagem clara na importação) |
| #10 Stutter de som e glitches | dl-180114, dl-180615 | Rajadas de draws pulados (P2) + tradução síncrona de shaders de até 722 ms (P6) | média-alta | P2/P6 pendentes |
| #11 DS1 não abre; iluminação no DS2 | nenhum | Sem log. Iluminação do DS2 provavelmente é P5 | baixa | Pedir log |

### Padrões

- **P1 — XEX errado:** a função não está na tabela recompilada, o jogo sai ou dá SIGSEGV em 0xc8. Aparece em 4 aparelhos. → `ca69ea9`.
- **P2 — draws pulados (`configure_pipeline`, `edram_mode=4`):** em todas as GPUs, por causa de `souls_async_no_placeholder`. Gera 1 linha de ERROR por draw (até 9.203/s), I/O na thread da GPU. → Rebaixar o log e limitar a taxa.
- **P3 — paradas de 20–60 s com o menu lateral aberto:** `pauseOnMenus` sem log. → Registrar pausa/retomada e descontar das métricas.
- **P4 — Mali r44p1 sem `vertexPipelineStoresAndAtomics`:** só aviso; 0 erros de memexport.
- **P5 — preset Mali (fp16, 7e3→R11G11B10, host_2x→1x):** perda de alpha e banding em gradientes escuros. → A/B no Poco.
- **P6 — DS2 limitado pela GPU no Mali + tradução síncrona de shaders** (722–938 ms).
- **P7 — Turnip axfl3 no Adreno 619:** device lost (isolado).
- **P8 — morte silenciosa após a cache de pipelines** (Xclipse 540, Adreno 660 com API 1.1.128).

Problemas sem issue:
- ISO do DS1 no slot do DS2 (coberto por `ca69ea9`);
- 48 falhas de importação ("Imagem não reconhecida");
- erros XMA "no bits to copy" no DS1.

**Nenhuma issue foi respondida.** A regra é responder só depois de validar em aparelho.

## 5. DS3

- PKG encontrado: `~/Downloads/Dark Souls 3 GOTY v1.03/` (`CUSA07439_01_Game_Full` + `02_Patch_v1.03`).
- Ainda não foi copiado para o projeto.

## 6. Bloqueios / decisões do desenvolvedor

1. **Licenças (Fases 2 e 5):** `ds2-sotfs-recomp`/`ds3-recomp` são GPLv3 e `gow3`/`tlou` GPLv2. O Bonfire não tem licença declarada. Copiar código deles obriga o Bonfire a virar GPL. É preciso decidir antes de importar qualquer código.
2. **Poco X6 Pro:** aprovar "Instalar via USB" no aparelho (Opções do desenvolvedor do HyperOS).
3. **Mi A3 e RG Cube:** ligar e conectar para a validação dos alvos.
