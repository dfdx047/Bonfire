# Estado geral e pendências — Bonfire / DarkSoulsAndroid

**Data:** 2026-12-11 (fim da sessão a pedido do desenvolvedor)
**Branch:** `dev/bonfire-0.5`, HEAD `026685b`, 86 commits à frente de `origin/main`. **Nada foi enviado ao GitHub.**
**Versão no Gradle:** `0.6.0` (`versionCode 14`). APK de release local: `APK/versao-jogavel/Bonfire-v0.6.0.apk`.
**Relatórios técnicos detalhados:** `reports/00`–`reports/12`. A camada Mali do DS3 está em
`relatorios/2026-12-11_ds3-mali-camada-vulkan.md`.

---

## 1. Resumo em uma tabela

| Frente | Estado | Onde está o detalhe |
|---|---|---|
| Launcher Bonfire (home) | **Pronta.** Três capas (DS1, DS2, DS3) com o mesmo componente e os mesmos efeitos (parallax, brasas, halo, brilho). INICIAR, CONFIGURAÇÕES e SAIR funcionam por toque e por controle. O chip "Ajustes" saiu. | commits `57ea3da`, `34fec34`, `5df7cd9`, `e849e4e`, `e2eebdc` |
| DS1 Xbox 360 | Estável (v0.6.0). 1080p no Odin 3 (960x540 a 2x). | `reports/02`, `reports/05` |
| DS1 PC (DFDRecomp + DXVK) | Estável. Troca automática do overlay, PT-BR por sobreposição, DXVK automático. O DS1 avisa "não fechou com Quit Game". | `reports/09` |
| DS2 SotFS (Xbox 360) | Estável. Odin 3 a 60 FPS; Poco ~29 FPS; Mi A3 ~24 FPS. | `reports/10` |
| **DS3 no Odin 3** | **Jogável a 1080p60** pelo Bonfire. Importação, validação do AOT, gráficos ao vivo, toque e controle, menu lateral e saída limpa. | `reports/11`, `reports/12` |
| **DS3 no Poco X6 Pro (Mali-G615)** | Imagem **correta** do título ao mundo, mas a **11–12 FPS** no mundo (meta: 30). | arquivo da camada Mali |
| DS3 no RG Cube (Mali-G57) | Instalado (DS3 Recomp + Bonfire), dump no cartão SD. **Ainda não testado.** | seção 4 |
| DS3 no Mi A3 (Adreno 610) | Chega ao mundo, mas a **3–4 FPS** e com imagem errada (azul ou preta). Na prática, inviável. | `reports/12`, seção "Mi A3" |
| Issues do GitHub | #7 e #9 fechadas. Seguem abertas: #5, #8, #10, #11, #12, #13 e **#14 (nova, sem resposta)**. | seção 6 |

---

## 2. O que foi feito nesta sessão (2026-12-10 → 2026-12-11)

### 2.1 DS3 dentro do Bonfire (validado no Odin 3)

- **Runtime no APK:** o DS3 Recomp vai em `jniLibs`, com libc++ próprio (`libc++_bbrt.so`) e os drivers Turnip Gen8
  V39 e v27 R3 (`1d844da`).
- **`Ds3GameActivity` no processo `:ds3`:**
  - recebe os quadros pelo bbpresent e o áudio por FIFO + AudioTrack;
  - tem toque, controle e HUD com troca MENU ⇄ COMBATE automática pelo canal de HUD (`patches/ds3/0001`);
  - mostra um contador de desempenho com níveis de detalhe.
- **Configuração:**
  - `Ds3Config` com perfis por GPU (Adreno 8xx/7xx/6xx, Mali);
  - todos os ajustes gráficos, incluindo a resolução da cena (540p/720p/1080p nativo) e o upscaler GSR;
  - importação e validação do AOT (SHA-256 + hash da imagem BBPROBE5) e `bb-prepare`.
- **Menu lateral no jogo:** aba Gráficos do DS3 ao vivo pelo `ctrl-live.state`. Os itens que só valem num próximo
  início ficam marcados como "Reinício pendente".
- **Layouts de toque próprios:** ✕ ○ □ △, L1/R1/L2/R2, OPTIONS e TOUCHPAD. O editor permite mover, redimensionar,
  ocultar e salvar por jogo.
- **"Voltar à Fogueira":** faz o Quit Game do próprio jogo pela fila `android-pad.queue` antes de encerrar.
- **Desempenho no Odin 3:**

  | Cena | Upscaler | FPS |
  |---|---|---|
  | 960x540 | GSR → 1080p | 60 (mediana 16,7 ms) |
  | 1280x720 | GSR → 1080p | 60 |
  | 1080p nativa | nenhum | ~42–45 |

- **Saída:** fica sempre em 1920x1080. O runtime do DS3 ignora `output_res`, e por isso a opção de resolução de saída
  foi retirada.

### 2.2 Launcher

- **Capa do DS3:** feita da arte enviada pelo desenvolvedor (960x1080, script `build/lab/ds3/cover/make_cover.py`).
  Ficou à direita do DS2, com o título no alto e os mesmos efeitos das outras capas.
- **Controle:**
  - LB/RB e o D-Pad trocam de capa, baixo leva ao menu de baixo, A inicia, X abre os ajustes do jogo em foco e Y as
    conquistas;
  - o primeiro D-Pad depois de um toque não se perde mais (`5df7cd9`);
  - o foco nas configurações aparece em âmbar, e B volta direto para a Fogueira (`e849e4e`).
- **Menu de baixo:** INICIAR, CONFIGURAÇÕES e SAIR agem sobre o jogo em foco, por toque e por controle (`e2eebdc`).
  Validado no Odin 3 (horizontal e retrato) e no RP5.

### 2.3 DS3 em aparelhos mais fracos

- **Perfil `armv8.0` no bb-recomp** (`patches/ds3/0002`): permite o AOT para o Snapdragon 665, que não tem LSE nem
  RCPC.
- **Locks desalinhados no armv8.0** (`patches/ds3/0003`): eles davam SIGBUS e agora usam spinlock. Os perfis padrão
  ficaram com o mesmo binário, conferido em uma amostra de 30 000 funções.
- **Memória do jogo em arquivo** (`BB_GUEST_MEMORY_DIR`, `patches/ds3/0004`): evita que o lmkd mate o jogo em
  aparelhos com pouca RAM. Script `tools/ds3/mia3_lowram.sh` (`--undo` desfaz).
- **Camada Vulkan `VkLayer_bonfire_mali`** para o driver Arm. Ela fez o DS3 rodar com imagem correta no Mali; os
  detalhes estão no relatório próprio.

---

## 3. Situação por aparelho (DS3)

| Aparelho | GPU | DS3 | Observação |
|---|---|---|---|
| AYN Odin 3 | Adreno 830 | **60 FPS a 1080p**, jogável | Ventoinha em **smart** (`fan_mode=4`). Jogos fechados no fim da sessão. |
| Poco X6 Pro | Mali-G615 r44p1 | Mundo correto a **11–12 FPS** | Testado pelo app DS3 Recomp + camada (`poco_setup.sh`). **O caminho pelo Bonfire ainda não foi testado no Poco.** |
| RG Cube | Mali-G57 | Não testado | Dump no SD. Usar o AOT `aot-pgo` e `DS3_CLUSTER_CULL=0`. |
| Mi A3 | Adreno 610 | 3–4 FPS, imagem errada | 16 KiB de LDS contra os 25 KiB que o shader de luzes pede. A GPU fica em ~270 ms por quadro. |
| Retroid Pocket 5 | Adreno 650 | Sem dump/AOT | Usado só para testar a launcher. |
| AYN Thor | Adreno 740 | Não usado | Conectado, sem testes nesta sessão. |
| Odin 2 Mini | Adreno 740 | **Fora de uso por pedido do desenvolvedor** | Um agente instalou o Bonfire nele antes da proibição; nada mais foi feito. |

---

## 4. O que ainda falta

### 4.1 Para liberar push e release (critério do desenvolvedor)

O desenvolvedor só libera o push e a release quando todos os itens abaixo estiverem prontos. Mesmo assim, é preciso
perguntar antes.

| Item | Estado |
|---|---|
| DS3 jogável | Só no Odin 3. Mali: Poco a 12 FPS, RG Cube sem teste. |
| Importação do DS3 na launcher | Pronta (pasta, AOT, validação). |
| Validação de tudo | Validado no Odin 3. Mali e regressão completa do DS1/DS2 com o APK novo ainda faltam. |
| Resolução alta | Pronta no Odin 3 (cena 720p e 1080p nativa). |
| Configurações gráficas do DS3 | Prontas (launcher + menu lateral). |
| Resolução do DS3 | A da cena é configurável; a saída é fixa em 1920x1080, por limite do runtime. |

### 4.2 Poco: de 12 para 30 FPS

Ordem sugerida:

1. **Refazer a medição em frio.** O thermalservice do Poco registrou **90 °C em estado crítico** (`mStatus=4`)
   durante os testes, e a medição de 12 FPS pode ter sido feita com a GPU em throttling. Os números atuais
   (`ab1_2.log`) são 12 FPS, 775 draws por quadro, GPU thread ocupada 72% em "GPU ticks", ou seja, limitado pela GPU.
   No fim da sessão o Poco estava a 35 °C.
2. Com o perfil de GPU por pass (`BONFIRE_MALI_GPUTIME=1`), atacar os maiores custos:
   - G-buffer 640x360;
   - luzes em tiles;
   - sombras 1024x1024;
   - passes a 1080p.
3. **Hoist de cópias:** levou os passes reabertos de 42 para 13 por quadro, mas só ganhou 11,2 → 12 FPS. Não é o
   gargalo principal.
4. **Candidatos:**
   - cena menor no perfil Mali;
   - sombras mais baratas;
   - menos passes a 1080p;
   - `DS3_CLUSTER_CULL`;
   - formatos menores no G-buffer, para caber no tile buffer do Mali.

### 4.3 Defeitos ainda abertos no Mali (Poco)

- **Glifos faltando** em algumas palavras de menu ("Load Game" e "Log In" aparecem com caixas). É outro bug, ainda
  aberto.
- **Barra de brilho** com um bloco escuro.
- O contorno do `gl_ClipDistance` descarta os planos de recorte do usuário. Até agora não houve erro visível, mas
  o efeito colateral existe.
- Desligar o `robustBufferAccess` perde o device: o renderer faz acessos fora do limite de verdade.

### 4.4 Outros pendentes

- **RG Cube:** levar a camada Mali e medir. É o mesmo driver Arm, mas a GPU é mais fraca.
- **Bonfire + camada Mali:** o APK empacota `build/lab/ds3/mali/layer/libVkLayer_bonfire_mali.so`.
  - É preciso recompilar a camada (`tools/ds3/mali_layer/build.sh`) antes do próximo APK, para levar a correção do
    `gl_ClipDistance`.
  - Depois, testar o INICIAR do DS3 no Poco pelo Bonfire.
- **Mi A3:** decidir se o DS3 fica de lado nele. A pergunta foi feita e ainda não teve resposta. Hoje, 20 FPS não
  são alcançáveis no Adreno 610.
- **Lacunas conhecidas:**
  - o aviso de "não fechou com Quit Game" no DS1 PC;
  - o voltar do sistema e a seta na tela das configurações vão para Mais (o B do controle já volta para a Fogueira);
  - falta teste com um controle físico de verdade (os testes foram por `adb input keyevent`);
  - os saves do DS3 no Odin 3 não saem pelo `adb`. Há um receptor só de debug (`ff57692`); os backups estão em
    `build/lab/saves-20261210-odin3-ds3*`.
- **SDK (DS1/DS2):** cache de shaders semente, pre-rotation e itens 5/6 do `reports/02`.

---

## 5. Estado dos aparelhos (o que foi alterado e como desfazer)

| Aparelho | Alteração | Como desfazer |
|---|---|---|
| Poco | DS3 Recomp (`com.lazaer.ds3`) instalado, dump em `/storage/emulated/0/DS3/CUSA07439`, camada em `files/bbport/mali/` e `bionic-local.sh` | `tools/ds3/mali_layer/poco_setup.sh undo` (mantém o app e o dump) |
| Poco | Save do DS2 | Backup em `build/lab/saves-2026-12-10-poco-ds2` |
| RG Cube | Play Protect para instalações por adb **desligado** (`verifier_verify_adb_installs=0`), com autorização do desenvolvedor | `adb shell settings put global verifier_verify_adb_installs 1` |
| Mi A3 | Jogos de PS2, Xbox e Wii U apagados (pedido do desenvolvedor); configuração de pouca RAM do DS3 | `tools/ds3/mia3_lowram.sh --undo`. O Mi A3 também é usado por outra sessão (app Dyad). |
| Odin 3 | Ventoinha voltou para smart (`fan_mode=4`); não mexer em `fan_mode`/`fan_speed` | — |
| RP5 | Teste da launcher | Backup dos saves em `build/lab/saves-20261211-rp5` |

No fim da sessão não há nenhum jogo rodando nos aparelhos. O Odin 3 e o Poco estavam frios, a cerca de 26–35 °C.

---

## 6. Issues do GitHub

| # | Título (resumo) | Estado | Próximo passo |
|---|---|---|---|
| 5 | Bugs visuais do DS1 no Poco | Aberta, respondida | Validar o preset Mali no DS1 do Poco |
| 8 | A25 (Mali-G68): DS1 trava, tela de carga por cima, toque fecha | Aberta, respondida | Precisa de um Mali parecido para reproduzir |
| 10 | Áudio picotando e glitches visuais | Aberta, respondida | Itens 5/6 (shaders assíncronos) |
| 11 | DS1 não abre, iluminação do DS2 | Aberta, respondida | Validar no Mali |
| 12 | S24 Ultra: luzes piscando no DS2 | Aberta, respondida | — |
| 13 | DS1 congela, DS2 fecha | Aberta, respondida | — |
| **14** | **DS1 com o overlay cortando o lado direito no Samsung DeX** (nova, 2026-12-11 06:06) | **Aberta, sem resposta** | Responder e investigar o layout em janela livre/DeX |

A regra continua: só fechar uma issue com a correção feita e validada.

---

## 7. Como retomar

1. Ler este arquivo, o relatório da camada Mali e o `PROGRESS.md`.
2. Poco frio: `tools/ds3/mali_layer/poco_setup.sh run`, entrar no mundo com
   `build/lab/ds3/mali/run/to_world.sh` e medir com `BONFIRE_MALI_GPUTIME=1`.
3. **Regras em vigor:**
   - nada de push nem release sem o critério da seção 4.1 e sem perguntar;
   - ventoinha do Odin 3 em smart;
   - não mexer no Odin 2 Mini;
   - no Poco, nada de `sed -i` nem `adb push` sobre arquivos do app; usar `run-as … cat >`;
   - fechar os jogos logo depois de cada teste.
