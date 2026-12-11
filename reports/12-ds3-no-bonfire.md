# 12 — Dark Souls III dentro do Bonfire

Data: 2026-12-10. Branch `dev/bonfire-0.5`.

Aparelho de validação: AYN Odin 3 (Adreno 830, tela 1920x1080). Tudo foi feito só pelo Bonfire: setup, início pelo
INICIAR, menu lateral e saída. Nenhum push e nenhum release.

## O que entrou

| Marco | Conteúdo | Commit |
|---|---|---|
| Empacotamento | O runtime do DS3 Recomp entra no APK em `jniLibs` (`libbbprobe.so`, `libbbprepare.so`, `libbbgpu.so`, `libbbcpu.so`, `libbbpresent.so`, camada Mali). O libc++ do NDK r29 foi renomeado para `libc++_bbrt.so` (NEEDED/SONAME na `.dynstr`). O Bonfire continua com o r28. Também entram o `run-bionic.sh` do release com caminhos sobrescrevíveis e os drivers Turnip Gen8 V39 e v27 R3. | `1d844da` |
| Patch do runtime | O canal de HUD publica `menu=<nível>;menuskip=` (`patches/ds3/0001`). Isso alimenta a troca MENU ⇄ COMBATE. | `15810d7` |
| M1 núcleo | `SoulsGame.DS3`, detecção de GPU, `Ds3Config` com todos os ajustes, perfis por aparelho, importação e validação do AOT (SHA-256 + hash da imagem BBPROBE5), `bb-prepare` e escolha de driver. | `609013a` |
| M1/M3/M4 jogo | `Ds3GameActivity` no processo `:ds3`: quadros pelo bbpresent, áudio por FIFO e AudioTrack, toque e controle, HUD com MENU/COMBATE, pausa por SIGSTOP, teclado do jogo e contador de desempenho. | `2f6583f` |
| M1 UI | Pílula e chip do DS3 no início. As telas Jogos e Gráficos do DS3 cobrem pasta, AOT, preparo, saves, perfil e todos os ajustes. | `f739aad` |
| Erros claros | As mensagens da pasta do dump e do AOT dizem a causa e o passo seguinte. | `b53ec75` |
| M5 | Aba Gráficos do DS3 no menu lateral, ao vivo pelo `ctrl-live.state`. Os itens de reinício ficam marcados e aparece a linha "Reinício pendente". A Sessão fica sem os itens do DS1/DS2. | `f438311` |
| Ajustes finais | O contador mostra o clock da GPU quando o kgsl não mede sob o Turnip. Os logs do DS3 entram no "Exportar logs". | `2b0b082` |

## Validação no Odin 3

**Setup.** Pela tela Jogos:
- A pasta `/storage/emulated/0/DS3/CUSA07439` foi detectada (CUSA07439 01.00).
- O AOT foi importado de `Download/bonfire-ds3-aot`, com SHA conferido.
- Em "Preparar e validar", o `boot-linked.bin` foi gerado e a imagem `2d68d980db99570d` confere.
- Com uma pasta errada (`/storage/emulated/0/DS3`), aparece "sem eboot.bin: escolha a pasta CUSA07439 do dump…" junto
  com o botão da pasta detectada.

**Início pelo INICIAR.**
- O título e os três diálogos (sessão anterior, rede, offline) passam por toque.
- **Continue** carrega o save no Cemitério das Cinzas. Os saves vieram do DS3 Recomp e foram copiados para
  `user_data/ds3/savedata`.

**Jogabilidade.**
- Foram mais de 5 min só com toque: analógico, câmera, RB, rolagem. Depois disso houve mais sessões de 1 min.
- O botão A do controle (KEYCODE_BUTTON_A) também funciona.
- O layout troca sozinho: COMBATE no jogo e MENU com o menu do jogo aberto (`menu=1` → `menu=3`).
- O AudioTrack fica ativo (48 kHz).
- Não houve crash nem `aot-misses`.

**Desempenho com o perfil Adreno 8xx · 1080p60.** Turnip Gen8 V39, cena 960x540 com GSR 2 para 1920x1080:
- Em 43 janelas de 600 quadros, a mediana média foi **16,74 ms (60 FPS)** e o pior 95º percentil foi 21,2 ms.

**Alta resolução**, escolhida no menu lateral ou no launcher:

| Cena | Upscaler | Mediana | 95º | FPS |
|---|---|---|---|---|
| 960x540 (padrão 8xx) | GSR 2 → 1080p | 16,7 ms | 17,8–21,2 ms | 60 |
| 1280x720 | GSR 2 → 1080p | 16,8 ms | 22,7 ms | 60 |
| Nativa 1920x1080 | nenhum | 23,2–24,3 ms | 25–32 ms | ~42–45 |

**Saída.** O runtime do DS3 desenha a tela e a UI sempre no 1920x1080 do jogo.
- O teste com `output_res=2560x1440` foi ignorado: buffers e UI ficaram em 1920x1080, porque a chave vale só para o
  Bloodborne.
- Por isso a opção de resolução de saída foi retirada. A tela mostra "Saída: 1920x1080" e indica que a nitidez extra
  vem da cena.

**Menu lateral.**
- Ligar o motion blur grava `DS3_MOTION_BLUR=1` no `ctrl-live.state`.
- O contador aparece na hora.
- Mudar a cena marca "Reinício pendente" e vale no início seguinte.
- "Voltar à Fogueira" volta ao launcher e encerra o processo `:ds3`.

**Regressão.** Com o APK final, o DS2 abre na tela de título a 60 FPS e o DS1 PC abre no diálogo inicial. O DS1
(Xbox) abriu com o APK do M1.

As capturas estão em `build/lab/ds3/bonfire/shots/`. O backup dos saves do Odin 3 está em
`build/lab/saves-20261210-odin3/`.

## Lacunas conhecidas

- O DS3 só foi validado no Odin 3. Os perfis 7xx, 6xx e Mali, o Turnip v27 R3 e a camada Mali (que vai no APK) não
  rodaram em aparelho: RP5 e Odin 2 Mini não têm o dump nem o AOT.
- Os erros do AOT (SHA diferente, AOT de outro `eboot.bin`) só foram revisados no código. O caminho feliz e o erro da
  pasta foram vistos no aparelho.
- "Novo jogo" não foi testado; o save carregado foi.
- Sair pelo menu lateral mata o processo sem o "Quit Game" do jogo. O DS3 avisa no início seguinte, mas o autosave do
  jogo cobre isso.
- Os rótulos do layout de toque continuam no estilo Xbox (A/B/X/Y, BK/ST). Não há rótulos de PS4 nem touchpad
  dedicado.
- Com o Turnip, a ocupação da GPU não é medida (o kgsl fica em 0) e o contador mostra o clock.
- O boot leva cerca de 35 s até o título e tem três diálogos do jogo (sessão anterior, rede, offline).

## Lacunas fechadas (2026-12-10, Odin 3)

- Toque: layouts próprios do DS3 (`layout_ds3_*_v1.json`) com ✕ ○ □ △, L1/R1/L2/R2, OPTIONS e TOUCHPAD. O editor faz mover, redimensionar, ocultar, "+" e salvar por jogo. A troca MENU⇄COMBATE continua. Os arquivos do DS1/DS2 não mudaram.
- Saída: "Voltar à Fogueira" no mundo faz o Quit Game pelo menu do jogo, pela fila `android-pad.queue`, com toques de 2 leituras. Com 6 leituras, a ~25 fps, o cursor andava duas casas. O app espera os saves ficarem quietos e reabre sem o aviso de sessão. Logo após carregar, o jogo ignora o OPTIONS por ~10 s, e a saída espera por isso.
- Novo jogo: título → criação ("Teste") → tutorial, gravado no slot 1. `userdata0000` não mudou. Os saves voltaram ao backup de antes do teste (md5 idênticos).
- AOT: com o SHA errado, a importação recusa e o AOT instalado fica intacto. Com o `image_hash` de outro eboot, a importação agora já mostra o erro. Capturas em `build/lab/ds3/bonfire/shots/147,153`.
- Boot: título em ~13,5 s a quente, não 35 s. Mais de 11 s são do próprio jogo (inicialização e logos que não pulam). O script caiu de 0,9 s para 0,37 s.
- "Resolução de saída" não está na tela: Gráficos > DS3 mostra só "Saída: 1920x1080". DS1 PC e DS2 abrem no Odin 3.

## Mi A3 (Snapdragon 665, Adreno 610 + Turnip, 3,6 GB; 2026-12-10)

- 1 FPS na criação: GPU. A prévia do personagem renderiza a 784x784 fixos, ~2x por quadro. O cs `57719986` (luzes em tiles) usa 25 KiB de LDS, e o A610 tem 16 KiB: o recompilador põe o LDS num SSBO com atômicos globais (~96 ms por despacho). Os light shafts custam ~68 ms. Com `DS3_SKIP_SHADERS=cs:57719986,ps:ed447dd4` só para passar, a criação chega a ~2 FPS. Save "Ashen" (Knight) no slot 1.
- Mundo: o lmkd matava o jogo no carregamento (memfd só vai para a zram). Correção: memória do jogo em arquivo (`BB_GUEST_MEMORY_DIR`, `patches/ds3/0004`, `tools/ds3/guest_memfile` para o v0.2). Com isso o Cemitério carrega: MemAvailable ~800 MB no mundo, antes ~150 MB e morte.
- Configuração: `tools/ds3/mia3_lowram.sh` (`--undo` desfaz).
- Desempenho no mundo (640x360, sem upscaler): ~3–4 FPS, GPU ~270–280 ms/quadro. G-buffer ~70 ms, cs `57719986` 33 ms, sombras ~11 ms, passes 1080p ~20 ms. O GSR 2 custa +88 ms. 20 FPS não é alcançável no A610.
- Imagem do mundo errada: só azul com as linhas de qualidade baixas (`build/lab/ds3/mia3/shots/j-world.png`, `k-world.png`) e preta com o padrão (`l-world*.png`). O título e os menus saem certos. Não é a consulta de buracos do arquivo, que foi tirada e a imagem continuou errada. A barreira com `UniformMemory` no SSBO do LDS (`build/lab/ds3/mia3/barrier-shmem-storage.diff`) deu device lost no carregamento 2 de 2 vezes, e por isso não entrou. Falta testar o mundo com o memfd e com o runtime sem a barreira.
