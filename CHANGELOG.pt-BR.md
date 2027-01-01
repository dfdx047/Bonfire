# Changelog

[English](CHANGELOG.md) · **Português** · [Español](CHANGELOG.es.md)

## v0.6.3 (01/01/2027) — Som no Dark Souls de PC, imagem inteira no Dark Souls de Xbox 360 e mais desempenho no Mali

**Download:** `Bonfire-v0.6.3.apk` (`versionCode 17`, Android 11+, ARM 64 bits). Instala por cima da `v0.6.2`, com os mesmos saves e jogos.

### Novidades
- **Dark Souls (PC) com som:** música, ambiente, golpes e menus, com o volume do launcher e silêncio em segundo plano. O motor de som vem do trabalho de [baey825-gif](https://github.com/baey825-gif/darksouls-odin-lite) (GPL-3.0).
- **Dark Souls (Xbox 360) mais rápido:** fora das Adreno de entrada, o quadro era desenhado em três partes; agora é uma só, com a mesma imagem. Em Mali e nas Adreno de entrada, a GPU também começa a cena mais cedo. Velocidade do jogo na mesma cena (30 é a normal): RG Cube 16,5 → 30, Retroid Pocket 5 24,7 → 30, Mi A3 19,6 → 30. No Mi A3, metade dos quadros é um intermediário feito pelo próprio jogo (15 imagens novas por segundo; antes, 9,8).
- **Dark Souls II (Xbox 360) mais rápido:** os vértices agora são lidos direto pela GPU, sem conversão no shader; vale também para o primeiro jogo. Mesma cena: RG Cube 20,3 → 23,7 FPS, Mi A3 19,9 → cerca de 23. A leitura veio do [DragonBlast](https://github.com/dfdx047/DragonBlast) (GPL-3.0).
- **Celular na tela virada (Adreno de entrada):** o jogo entrega a imagem já na rotação da tela, e o Android deixa de gastar GPU para girá-la.
- **Menos objetos aparecendo tarde:** na primeira abertura, o app compila durante a carga e os menus os shaders que o jogo sabidamente usa. Nenhum código do jogo vai no APK, só a lista.
- **Captura de quadros (`.dfc`)** no menu do jogo, na aba Sessão. A última captura vai no pacote de logs.
- **Remover ou reimportar o Dark Souls de PC não apaga mais o save:** o jogo gravava o save fora da pasta que o launcher guarda, exporta e sincroniza. Por isso, restaurar um backup também não tinha efeito. O save muda de lugar sozinho na primeira abertura.
- **Saves do Dark Souls de PC protegidos:** cada gravação completa ganha cópia e um histórico curto, e um save cortado volta para a última cópia boa ao abrir.
- **Atualização 1.03 do Dark Souls III pela launcher:** escolha o `.PKG` da atualização em Jogos > Dark Souls III. Ela fica ao lado do jogo, sem mudar os arquivos dele, e pode ser desligada ou removida. O APK já leva o código das versões 1.00 e 1.03.
- **Dark Souls III em português do Brasil:** textos, itens, diálogos e menus, com tradução feita para o Bonfire. O idioma se troca na página do jogo. Os arquivos do jogo não mudam.
- **Saves de todos os jogos:** Mais > Saves exporta e importa o progresso de cada jogo, com uma pasta sua para cada um e cópia automática ao sair, se quiser. Antes de importar, os saves atuais são guardados.
- **Dark Souls III mais rápido na Mali:** no Poco X6 Pro, a mesma cena foi de 13,7 para cerca de 29 FPS: o que fica escondido atrás do cenário não é mais desenhado, e os modelos distantes ficaram mais leves. Galhos finos muito distantes podem sumir. Medido no Cemitério de Cinza; áreas mais pesadas podem ficar abaixo.
- **Qual versão de cada jogo você precisa:** a página de cada jogo, na aba Jogos, diz a edição, a região e o código exatos da cópia que serve.
- **Dark Souls III mais frio:** o limite de FPS baixa em degraus quando o aparelho esquenta e volta quando esfria. Há a opção de 40 FPS nas telas que a comportam.

### Correções (Issues e Comunidade)
- **Saves e Station-Z:** o envio para a nuvem acontecia ao abrir o jogo, e não ao sair. Agora acontece ao sair.
- **Queda rara do Dark Souls III ao entrar no mundo:** duas partes do próprio jogo podiam escrever ao mesmo tempo no mesmo bloco de comandos da GPU em aparelhos mais lentos.
- **Instalação do Dark Souls III:** trocar de aba não cancela nem repete mais a extração; cópias de ISO e DLC cortadas no meio dão erro em vez de parecerem prontas.
- **Dark Souls III aberto com a tela bloqueada ou em pé:** o jogo parava num retângulo estreito. Agora espera a tela.
- **Teclado:** não cobre mais o campo de texto no Dark Souls III e no Dark Souls de PC.
- **Editor de controles:** trocar de layout não descarta mais o que você já mudou.
- **Drivers:** um pacote ruim com o mesmo nome não apaga mais o driver que funcionava.
- **Dark Souls (Xbox 360) com pacote de tradução completo:** os pacotes que trazem os arquivos `dvdbnd` inteiros trocavam também as regras do jogo pelas de outra revisão: o chefe do Asilo não dava a chave e a fogueira ficava sem "subir de nível". Agora só os textos, as vozes e os filmes do pacote são usados.
- **Importar ISO:** uma ISO boa podia ser recusada com o armazenamento ocupado por outra cópia. Agora o app tenta de novo antes de recusar.
- **Faixa azul ou escura no fim da imagem (#24):** abaixo de 100% de resolução o Dark Souls de Xbox 360 perdia as últimas linhas; a 100%, algumas GPUs mostravam uma faixa escura.
- **Imagem encolhida ou piscando com a resolução automática (#24):** quando o Dark Souls de Xbox 360 repetia um quadro, a cópia saía na escala errada. No Mi A3, 12 de 26 capturas erradas antes; nenhuma depois.
- **Dark Souls II com a imagem certa (Xbox 360):** sombras no lugar, luz completa com o driver da Qualcomm, luar sem ficar laranja em parte das aberturas, personagem sem ficar preto, e sem a linha clara na direita e a faixa borrada embaixo. Conferido quadro a quadro contra o desenho sem atalhos.
- **Sombras do Dark Souls (Xbox 360):** a profundidade era gravada pela metade em parte das cópias, e algumas sombras saíam erradas.
- **Fechamento raro ao compilar shaders (Xbox 360):** duas threads podiam preparar o mesmo shader ao mesmo tempo.
- **Tela preta ao abrir o Dark Souls (PC) em Adreno:** no Retroid Pocket 5 acontecia em 28 de 51 aberturas; depois da correção, em nenhuma de 12.
- **Outra revisão do disco (#19, #26):** o app reconhece as revisões que nunca abrem, diz qual Media ID serve e não abre mais uma tela preta. Cópias diferentes com o mesmo código não geram mais aviso.
- **Dark Souls (PC) (#26, #27):** erro de script não fecha mais o jogo; brilhos azuis nas paredes molhadas corrigidos; volta do segundo plano sem travar; falha ao abrir explicada na tela; todos os quadros desenhados chegam à tela (no Mi A3, de 5,9 para 11,7 FPS).
- **Relógio da GPU preso (Adreno):** depois de um jogo de Xbox 360, a GPU podia ficar no relógio mínimo e deixar o jogo seguinte lento.
- **Dark Souls III (#22, #28):** usa o driver escolhido na aba Drivers; recusa antes de extrair um pacote de versão sem suporte e diz as aceitas; registra o pipeline que derruba o driver da Mali e evita repeti-lo; perfil próprio para Adreno 610/618/619.
- **Trocar de driver não apaga mais os caches de shader (#8):** cada driver tem o seu.
- **Modo seguro (#8):** não desliga mais as otimizações para sempre.
- **GPU que para de responder:** o app fecha o jogo com um relatório e abre a próxima vez num perfil seguro, uma única vez.
- **Launcher (#8):** não gasta mais processador com o jogo aberto e não desfaz o que foi mudado no menu do jogo.
- **Dark Souls (PC) a 30 FPS (#27):** o jogo gastava quase um núcleo inteiro esperando o próximo quadro; agora gasta metade (Retroid Pocket 5: 86% → 48%).
- **Blocos azuis com o driver PanVK (#8):** corrigidos nas Mali G57, G68, G77 e G78.
- **GPU abaixo do mínimo (#25):** aviso antes de iniciar. O Dark Souls III também avisa na Adreno 610 e na Mali-G57, onde foi testado e não é jogável.
- **Launcher em telas estreitas e quadradas:** títulos e menu não saem mais cortados.

---

## v0.6.2 (17/12/2026) — Hotfix: Blindagem de Release & Motor DS3, Conquistas DS3, Notificação de Atualização, ADPF em Todos os Jogos e Correções

**Download:** `Bonfire-v0.6.2.apk` (175 MB, `versionCode 16`, Android 11+, ARM 64 bits). **Instala direto por cima da `v0.6.1` ou anteriores** (mesmo pacote `com.dfdx047.bonfire` e mesma assinatura — seus saves e jogos são preservados).

### Novidades
- **Dark Souls III (PS4) — `libbbaot.so` e Extrator de `.PKG` embutidos no APK:** agora basta fornecer o **`.PKG` (fPKG)** ou a pasta extraída do Dark Souls III! O código nativo recompilado (`libbbaot.so` ARMv8.0-A universal) e o extrator nativo de `.PKG` PS4 (`libpkgtool.so`, com suporte a jogo base, update e DLC + progresso em bytes + cancelamento) já vêm integrados dentro do APK, sem precisar de ferramentas externas.
- **Conquistas (Troféus PS4) do Dark Souls III:** catálogo completo dos **43 troféus oficiais** em PT-BR/EN/ES (1350 pts + Platina automática), extração automática dos ícones oficiais diretamente do `sce_sys/trophy/trophy00.trp` do usuário, toast in-game ao desbloquear, aba dedicada em **Conquistas** e sincronização com o **Station-Z Cloud** (`conquistas.json`).
- **ADPF (Android Dynamic Performance Framework) em todos os 4 jogos:** `PerformanceHintManager.Session`, `GameManager.setGameState` e monitoramento térmico (`PowerManager` headroom) integrados em **DS1 Xbox, DS2 Xbox, DS1 PC e DS3 PS4** para melhor estabilidade de frame-time em Adreno e Mali.
- **Notificação Android de nova versão + auditoria do auto-updater:** canal dedicado de notificações (`bonfire_updates`) com suporte a `POST_NOTIFICATIONS` no Android 13+; tocar na notificação abre direto o diálogo de atualização. Corrigido o parser trilíngue das notas de lançamento no verificador de atualizações.
- **Blindagem automática de Release (`verifyReleaseEngines`):** todo build Release agora exige e valida automaticamente todos os motores e recompilados empacotados (DS1 Xbox, DS2 Xbox, DS1 PC + DXVK, DS3 + `libbbaot.so` + `libpkgtool.so` + `libc++_bbrt.so` + `libVkLayer_bonfire_mali.so` + drivers Turnip).

### Correções (Issues e Comunidade)
- **Dark Souls (PC) — Teclado para nome do personagem (#21):** adicionado botão discreto **⌨** nos menus do DS1 PC (oculta automaticamente no 3D) que abre diálogo nativo do Android com teclado virtual automático, injetando caracteres via Win32 + DirectInput8, além do botão **Enviar ESC**.
- **Troca de driver & Mali-G68 (#8):** limpeza automática do cache compartilhável de shaders (`cache/shaders/shareable`, `.xsh`/`.vk.xpso`) ao alternar driver, evitando crashes no compilador `libGLES_mali.so` (preservando os caches por chave de driver).
- **TOML somente-leitura (#8):** `GameConfig.save()` protegido com `runCatching`, evitando crash por `EACCES` no boot quando um `.toml` está somente-leitura.
- **ZeroFG em Vulkan < 1.3 (#8):** aviso visual explícito na tela de Desempenho quando o driver do sistema não suporta Vulkan 1.3.
- **Importação ZIP do DS1 PC:** mensagem clara e localizada quando o arquivo `.zip` usa método de compressão incompatível (não-DEFLATE).

---

## v0.6.1 (17/12/2026) — Dark Souls III (PS4), Dark Souls (PC / DXVK), DRS, ZeroFG, Station-Z Cloud e grandes correções

**Download:** `Bonfire-v0.6.1.apk` (123 MB, `versionCode 15`, Android 11+, ARM 64 bits). **Instala direto por cima do `Bonfire-v0.4.5.apk`** (mesmo pacote `com.dfdx047.bonfire` e mesma assinatura — não precisa desinstalar, seus saves e jogos são preservados).

<p align="center">
  <img src="docs/screenshots/v0.6.1/01-home-fogueira.jpg" width="49%" alt="Tela inicial Fogueira com DS1, DS2 e DS3">
  <img src="docs/screenshots/v0.6.1/02-graficos-pc-dxvk.jpg" width="49%" alt="Configurações de Gráficos PC (DXVK + Vulkan)">
</p>
<p align="center">
  <img src="docs/screenshots/v0.6.1/03-jogos-verificacao.jpg" width="49%" alt="Aba Jogos com DS1, DS1 PC, DS2, DS3 e Media ID">
  <img src="docs/screenshots/v0.6.1/04-graficos-drs-zerofg.jpg" width="49%" alt="ZeroFG, resolução interna 1080p e DRS">
</p>

### Dark Souls III (PS4, embutido no Bonfire)
- **Runtime DS3 embutido (`:ds3`):** roda Dark Souls III (PS4 `CUSA07439` / `CUSA03388` / `CUSA03365`) direto pelo Bonfire a partir do seu dump e `libbbaot.so`, com controles de toque PS4, menu lateral e encerramento limpo (0 processos órfãos).
- **Suporte Adreno e Mali:** drivers Turnip embutidos (Gen8 V39-patched e v27.0.0-R3) para Adreno + camada Vulkan Mali (`libVkLayer_bonfire_mali.so`) com preset `MALI_LOW` (validado a **1080p60** no AYN Odin 3 e **20–21 FPS** em 3D no Poco X6 Pro / Mali-G615).
- **Validação de dump, DLCs e AOT:** detecta `sce_module/`, DLC1 (*Ashes of Ariandel*) e DLC2 (*The Ringed City*), avisa divergência de hash AOT e adiciona `Português (BR)` (`17`) no seletor de idioma do DS3 (para dumps `CUSA03388`).

### Dark Souls: Prepare to Die Edition (PC / DFDRecomp + DXVK)
- **Suporte nativo ao DS1 PC:** recompilação estática + seleção automática de DXVK (`DXVK 2.7.1` em Vulkan 1.3 + `maintenance5`, `dxvk-native 1.9.2b` em Vulkan 1.1 / Adreno 610 / Mali-G57). Validado em 3D a **45–52 FPS** (720p) no Retroid Pocket 5 e **30 FPS** (450p) no Xiaomi Mi A3.
- **PT-BR embutido, menu Gráficos PC e Quit Game limpo:** aba dedicada **Gráficos (PC)** no launcher e no menu lateral (resolução 450p–1080p, 30/60/Livre, AA, Motion Blur, VSync, FrameGen DXVK, FP16, log de depuração), `WM_QUIT` + `Voltar à Fogueira` com `Sair do jogo` automático (eliminando o aviso de saída incorreta e tela preta ao relançar), teclado Android e proteção da pasta `saves/`.

### Dark Souls 1 & Dark Souls II (Xbox 360)
- **1080p real no DS1 Xbox (`960×540 @ 2x`), Resolução Dinâmica (DRS `360p ↔ 720p`) e ZeroFG** (Desempenho / Equilibrado / Qualidade, `2×` / `4×`).
- **Tradução PT-BR embutida no DS1 Xbox**, tradução assíncrona de shaders no DS2 e **0 underruns de áudio** (callbacks ritmados + prioridade alta).
- **Correções de iluminação/alpha/banding em Mali (#5, #11):** desligados `swordman_ps_fp16`, `render_target_7e3_as_r11g11b10` e `souls_host_2x_as_1x` na Mali (validado no Poco X6 Pro em DS1 a **30 FPS** e DS2 Ver. 1.10 + DLC a **29–30 FPS**, com **0 underruns**).

### Station-Z Cloud Saves e Conquistas
- **Integração auditada (`:stationz-cloud`):** sincroniza saves dos 4 jogos (excluindo caches e a DLC de 1,1 GB do DS2) e exporta conquistas de DS1/DS2 (`conquistas.json` + ícones locais) com rodapé opcional no toast e merge sem perda de conquistas ao restaurar. Funciona de forma 100% transparente (no-op) sem o app Station-Z.

### Launcher, Importação e Correções de Issues
- **Nova Home Fogueira com 3 capas** (DS1 / DS2 / DS3), subtítulo dinâmico `Port de PC (DXVK)`, barra inferior responsiva em retrato estreito (sem corte em `SAIR`) e seletor `DS3` na aba **Jogos**.
- **Validação de revisão de disco e Media ID (#16, #19, PR #20):** compara SHA-1 completo, exibe `Title ID`, `Media ID` (`23025213` DS1 / `458B3E06` DS2) e `XEX SHA-1` em **Jogos**, registra aviso no log e exibe confirmação não bloqueante antes de iniciar. Valida também cabeçalho ZIP e STFS Title ID (`0x465307E4`) da DLC do DS2.
- **Correções das issues da comunidade:** overlay/viewport em Samsung DeX e janelas livres (#14), crash de ripple no menu lateral (#8), descarregamento completo do driver Vulkan alternativo ao voltar para "Driver do sistema" (#8), deduplicação de chaves no `TomlLite` (#8), caminhos reais no `SaveManager` e redução do flood de logs (#10).

### Limitações conhecidas
- **Áudio do DS1 PC:** ainda em stub (sem som in-game por enquanto).
- **DS1/DS2 Xbox 360:** compatíveis apenas com a revisão base recompilada (`Media ID 23025213` / `458B3E06`).

---

## v0.4.5 (04/12/2026) — correção de crashes em 1440p/4K, overlay de tradução/dublagem e DS2 720p mais rápido

**Download:** `Bonfire-v0.4.5.apk` (Android 11+, ARM 64 bits). **Instala direto por cima do `Bonfire-v0.4.3.apk`** (mesmo pacote `com.dfdx047.bonfire` e mesma assinatura — não precisa desinstalar, seus saves e jogos são preservados).

<p align="center">
  <img src="docs/images/ds1_ptbr_overlay.jpg" width="49%" alt="DS1 rodando com overlay de tradução + dublagem PT-BR">
  <img src="docs/images/ds2_poco_720p_v045.jpg" width="49%" alt="DS2 SotFS a 720p no Poco X6 Pro (v0.4.5)">
</p>
<p align="center">
  <img src="docs/images/launcher_ptbr_overlay.jpg" width="26%" alt="Seletor de idioma e overlay PT-BR/dublagem à parte no Launcher">
</p>

### Correções
- **Crashes em 1440p e 4K corrigidos na Mali (DS1 e DS2)**: corrigido o fechamento ao carregar o mundo em 2x / 3x na Mali (além de um null-check em `pixel_shader` para passes depth-only). Validado em 5 testes consecutivos no Poco X6 Pro (`DS1 1440p` x2, `DS1 4K`, `DS2 1440p`, `DS2 4K`) com zero crashes.
- **Backtrace nativo nos logs**: falhas nativas agora gravam sinal e pilha de chamadas completa no log.
- **Correção para Turnip (Adreno 7xx/8xx)**: desativado `swordman_skip_memory_turnip` por padrão para manter a escrita na memória do guest nos resolves no Turnip (evitando `VK_ERROR_DEVICE_LOST` / falhas de GPU no Turnip).
- **Layout do seletor de Idioma corrigido** na aba **Jogos**, evitando que textos longos espremam o rótulo.

### Novos recursos
- **Overlay de tradução e dublagem PT-BR à parte (DS1 e DS2)**: nova camada de overlay no VFS (`mods/<jogo>/ptbr`) montada sobre `game:` sem alterar nem substituir os arquivos originais do disco ou os outros idiomas (`default.xex` é sempre protegido). Importe qualquer mod de tradução/dublagem de Xbox 360 via **Importar ZIP** ou **Importar pasta** (pastas aninhadas da comunidade, como Central de Traduções, são alinhadas automaticamente) e ative/desative quando quiser na aba **Jogos**. Validado ao vivo no Poco X6 Pro com Dark Souls 1 Tradução + Dublagem PT-BR v1.3.
- **Seletor de idioma do jogo** por título em **Jogos** (`Automático`, `Português`, `English`, `Español`, `Français`, `Deutsch`, `Italiano`, `Polski`, `Русский`, `日本語`).
- **Botão de importação do Disco 2 / DLC do DS2** direto na aba **Jogos** (importa o Compatibility Pack / pacotes STFS sem copiar arquivos manualmente).

### Desempenho
- **DS2 a 720p no Poco X6 Pro (Mali-G615)**: atalho `7e3 → A2B10G10R10` zerou os reenvios de textura em 720p (`0,00 ms`, iluminação limpa) e o `dbz3_render_into_texture` passou a ativar nos quads de pós-processamento do DS2. No Poco X6 Pro subiu de **27–28 FPS → 31,2 FPS de média (31,9 FPS mediana, 32,1 ms)**.
- **Adreno 825 (Snapdragon 8s Gen 4)**: DS1 e DS2 validados em **1440p / 30 FPS** com o driver do sistema Qualcomm (evite o `Turnip_v27.0.0-R3` experimental em a8xx devido a `VK_ERROR_DEVICE_LOST` no KGSL).

### Problemas conhecidos
- DS2 a 1440p: o lado esquerdo da imagem sai cortado.
- DS1 a 360p: pequena barra verde no canto inferior esquerdo. DS1 a 720p: faixa escura fina na borda direita.
- DS2 a 720p nativo na Mali-G615 fica em ~31–32 FPS; ative o **ZeroFG** em Gráficos para 60 FPS na tela.

---

## v0.4.3 (03/12/2026) — primeira versão pública como Bonfire

**Download:** `Bonfire-v0.4.3.apk` (Android 11+, ARM 64 bits). Testada no Poco X6 Pro (Mali-G615), no Anbernic RG
Cube (Mali-G57) e no Xiaomi Mi A3 (Adreno 610).

### Nome novo: Bonfire

- O projeto, o app e o pacote agora se chamam **Bonfire** (`com.dfdx047.bonfire`).
- Esta versão instala **ao lado** das versões de teste antigas (`com.dfdx047.darksouls`), não por cima. Os arquivos
  dos jogos e os saves agora ficam em `Android/data/com.dfdx047.bonfire/files`: mova ou importe de novo uma vez.

### Correções

- **Listra preta / faixa preta a 540p e 360p** (mais visível no Anbernic RG Cube, também na Adreno): uma listra preta
  vertical no meio da imagem e uma faixa preta na borda direita com `draw_resolution_percent` a 50 % / 75 %.
  Causa: o jogo limpa o buffer de iluminação de 512x360 em duas partes que, abaixo de 1x, terminam no meio de um tile
  da EDRAM; três pontos (transferências cor↔profundidade, cópia da profundidade para resolves de cor e a checagem de
  "transferências sobrescritas") trabalhavam em coordenadas sem escala. Corrigido nos três, e a cópia cor→profundidade
  correspondente é mantida no caminho de render targets diretos quando a resolução é reduzida. 720p não muda.
- **DS2 a 720p mais rápido**: os quatro buffers 1280x720 agora usam o atalho resolve → textura (a memória do guest
  continua sendo escrita), em vez de serem reenviados a cada quadro. Poco X6 Pro: **23 → 27–28 FPS**, GPU
  **41,5 → 34 ms** por quadro.

### Incluído desde as últimas versões de teste (0.4.0 – 0.4.2)

- Tela de conquistas e avisos de conquista dentro do jogo.
- Música e efeitos sonoros no launcher (dá para desligar), navegação completa por controle no launcher.
- Menu lateral dentro do jogo (gráficos, controles, sessão) e layout minimalista dos controles na tela, que troca
  entre menus e combate.
- Limitador de FPS real no DS2 (30 / 60 / ilimitado) e geração de quadros ZeroFG v1.1.0 com backend de
  compatibilidade para Mali e para o driver Qualcomm do sistema; cadência certa em telas de 60/90/120 Hz.
- Instalador automático da DLC STFS do DS2 (Compatibility Pack) e 46 correções de chamadas indiretas no DS2.
- Otimizações para Mali Valhall (pixel shaders fp16, render targets R11G11B10, MSAA 2x → 1x, correções de driver) e
  render targets diretos seletivos no DS2.
- Corrigido o fechamento ao trocar de driver Vulkan, verificação de compatibilidade e volta automática para o driver
  do sistema.
- Menos travadinhas (pool de texturas pré-alocado), áudio com buffers de 10 ms, núcleo principal fixado, saída limpa.

### Problemas conhecidos

- 1440p e 4K podem **fechar ao carregar o mundo** na Mali (DS1 a 1440p, DS2 a 4K no Poco X6 Pro).
- DS2 a 1440p: o lado esquerdo da imagem sai cortado.
- DS1 a 360p: pequena barra verde no canto inferior esquerdo. DS1 a 720p: faixa escura fina na borda direita.
- O DS2 é limitado por GPU e CPU em celulares intermediários-topo (Poco X6 Pro: 27–28 FPS a 720p). 720p60 está no roadmap.
