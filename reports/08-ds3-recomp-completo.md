# 08 — DS3: recompilação estática no PC e primeiro boot em aparelho

Data: 2026-12-10 · Sprint v0.6.0, frente 1.

## Estado na sprint (resumo para quem decide)

- **Não embutido na v0.6.0.** A meta da sprint ("`SoulsGame.DS3` + `Ds3GameActivity` jogável em Adreno e Mali") não
  cabe numa sprint: a estimativa honesta é de 4–7 semanas (seção 4), e Mali não é suportado nem pelo runtime de
  origem (Bloodborne-Android). A v0.6.0 mantém o chip que abre o app DS3 Recomp.
- **Provado nesta sprint:**
  - a recompilação estática do DS3 roda no PC (70–82 s, zero falhas de lift) a partir dos PKGs locais;
  - o `.so` gerado no PC, com o runtime de núcleo + 0108/0110/0112, **chega ao jogo no Odin 3** (Cemitério das
    Cinzas, controlável, ~14 FPS em 1080p nativa), sem crash em ~5 min.
- **Próximo passo:** resolução da cena (960x540) e patches de desempenho do DS3 Recomp, depois a `Ds3GameActivity`
  (present por socket, áudio por FIFO, pad e IME por arquivo).
- Nenhum código ou dado do jogo entra no APK; os derivados ficam em `build/lab/ds3/` (ignorado pelo git).

---


Data: 2026-12-10 · Máquina: Linux x86-64 (CachyOS), 24 núcleos, 30 GB RAM · Nenhum aparelho usado (sem adb).
Não foi feito nenhum commit e nenhum arquivo versionado foi alterado. Tudo o que foi gerado está em `build/lab/ds3/`
e `external/ds3_src/`, os dois ignorados pelo git.

## Resumo

- **O pipeline roda no PC e gera o ARM64.** Do PKG ao `libbbaot.so` (biblioteca AArch64 com o código do DS3
  recompilado) foram uns 3 minutos de máquina, com zero falhas de lift e zero traps.
- A biblioteca gerada a partir do 1.00 tem a **mesma image hash que os dados do DS3 Recomp** (`2d68d980db99570d`).
  O catálogo montado igual ao do APK v0.2 também bate (`359c5ddab7be88da`).
- Os símbolos do `libbbaot.so` resolvem contra o `libbbcpu.so` compilado com o NDK r29.
- O runtime Android (bb-probe, libbbgpu, libbbcpu) com os patches DS3 de núcleo (0001–0107) compila no PC em
  cerca de 2,5 min. O recompilador de celular (`libbbrecomp.so`) também compila, a partir do código-fonte.
- **Atualização (seção 5): testado no Odin 3.** Com o núcleo + 0108/0110/0112, o jogo chega ao Cemitério das
  Cinzas jogável, a cerca de 14 FPS.
- **O patch 1.03 é um problema.** Todos os dados do DS3 Recomp (catálogo de variantes, entradas extras, guards,
  endereços no runtime) são do eboot 1.00. O recompilador não confere os bytes originais, então aplicar o catálogo
  1.00 no 1.03 gera uma biblioteca "válida" e silenciosamente errada.

## 1. O que rodou de fato

### 1.1 Extração dos PKGs

| Item | Valor |
|---|---|
| Ferramenta | `ps4-pkg-tool` (ps4-pkg-tools @45baeda = código PKG/PFS do shadPS4, com os patches do rebuild tool), build de host em 21 s |
| Patch 1.03 (1,2 GB) | 2 s, 526 arquivos, rc=0 |
| Base (23,4 GB) | 67 s, 15.521 arquivos, rc=0 |
| param.sfo base | `CUSA07439`, APP_VER **01.00**, cat. gd, "DARK SOULS III: The Fire Fades Edition", EP0700-CUSA07439_00-DARKSOULS3BST000 |
| param.sfo patch | APP_VER **01.03**, cat. gp |
| eboot.bin | 1.00: sha256 `83c9935a…`, 83,5 MB · 1.03: sha256 `13b7ca5b…`, 83,6 MB |

Comandos:

```
external/ds3_src/rebuild-tool/shared/pkg-tool/build_pkg_tool.sh host
ps4-pkg-tool "<PKG do patch 1.03>" build/lab/ds3/pkg/patch
ps4-pkg-tool "<PKG base 1.00>" build/lab/ds3/pkg/base
```

A pasta mesclada 1.03 (`game/CUSA07439-1.03`) é uma cópia com reflink (btrfs), base + patch por cima: não ocupa
espaço extra.

### 1.2 Build do recompilador (Bloodborne-android-rebuild-tool @6ebb33b + 10 patches DS3)

- Clone local em `external/ds3_src/rebuild-tool`. Os **10 patches** de `ds3-recomp/patches/rebuild-tool` aplicam
  limpos, em ordem: jump tables, SSE4.2, TSO, PGO hooks, function sections, dispatch guards, prefetch.
- Build de desenvolvedor com o **LLVM 23.1.5 do sistema**. O upstream fixa a 23.1.3; para o PC isso não pesa.
  - Comando: `cmake -S . -B out/recomp-build -G Ninja`, com configure em 11 s (baixa o FEX 2609.1).
  - Build com `-j24` em 18 s, sem erros.
  - Saída: `bb-recomp` 1.3.0, 5,4 MB, ligado dinamicamente ao libLLVM.
- O NDK r29 (`~/Android/Sdk/ndk/29.0.14206865`) é usado pelo `--game` para ligar o `.so` AArch64, via `BB_NDK`.

### 1.3 Recompilação do eboot.bin

Variáveis usadas em todas as execuções: `BB_SKIP_GAME_CHECK=1` (o modo jogador só aceita Bloodborne 1.09 sem ela),
`--jobs 22`, `TMPDIR=build/tmp`.

| Execução | Opções | Tempo | Pico RAM | Funções / units | Falhas | `libbbaot.so` |
|---|---|---|---|---|---|---|
| **1.00 "DS3"** | `--variants data/ds3_patches --extra-entries data/ds3_extra_entries.txt --tso=mono` | **82 s** | 10,0 GB | 143.594 / 146.817 | 0 lift, 0 trap | **121,9 MB** |
| **1.00 "igual ao app v0.2"** | catálogo `ds3_patches` + `hooks-ds3-fe` + `ds3-aspect` (hash **359c5ddab7be88da**, o mesmo que o APK espera), `--host armv8.2 --tso=mono`, extra entries, `BBR_DISPATCH_GUARDS=dispatch_guards_v1.tsv` | 70 s | 9,5 GB | 143.594 / 146.817 | 0 / 0 | 122,2 MB |
| **1.03** | `--no-variants --tso=mono` | 70 s | 9,5 GB | 143.667 / 146.876 | 0 / 0 | 121,5 MB |
| 1.03 + catálogo 1.00 (teste) | `--variants data/ds3_patches` | 71 s | — | — | "0 skipped" | **apagado: saída errada** |

Detalhes da execução 1.00 "DS3":

- Código do jogo: `.text` de 104,9 MB.
- Saltos indiretos: 15.819, com 3.638 jump tables e 0 sem resolver.
- Memória: 2,1 M loads atômicos e 1,0 M stores atômicos (TSO mono).
- Variantes: 3 construídas. Hooks: 2 sítios.
- Tempo de CPU somado: codegen 846 s, otimização 152 s, lift 42 s.
- Imagem do jogo: 79,2 MB, com libc.prx e libSceFios2.prx ligados. São 777 imports, dos quais 606 ficam para o
  runtime HLE.
- O `libbbaot.so` foi conferido contra a imagem: **ABI 2**, hash `2d68d980db99570d`, a mesma escrita nos
  catálogos do DS3 Recomp. Isso confirma que o nosso PKG base é exatamente o dump que eles usam.

O que é o `libbbaot.so`:

- ELF AArch64 com páginas de 16 KB. Dependências: `NEEDED libm.so, libbbcpu.so`.
- 17 símbolos indefinidos (9 `bbr_*` e 8 funções de libm), 26 exportados (`bbr_units`, `bbr_funcs`,
  `bbr_image_hash`…).
- Teste de link com o NDK r29 contra `libbbcpu.so` (compilado de `Bloodborne-Android/cpu`), usando
  `-Wl,--no-undefined -Wl,--no-allow-shlib-undefined`: **OK**.

O patch 1.03 em detalhe:

- A imagem do 1.03 tem 73 funções a mais e o código deslocado (o trecho do sítio de resolução do 1.00 aparece por
  volta de +0xA400 no 1.03).
- Os bytes diferem em **todos** os sítios conferidos: `0x210f237` (resolução da cena), `0x210f4a0`, `0x21331cd` e
  `0x2133200` (spin barrier) e `0x8a3d80` (entrada extra).
- O formato do catálogo (`w <addr> <bytes>`) não traz os bytes originais. Por isso o recompilador aceitou o
  catálogo 1.00 no 1.03 e "construiu 6 variantes" em lugares errados.
- No runtime, a escrita do patch de resolução cairia em código aleatório.

### 1.4 Além do pedido: o runtime Android e o recompilador de celular

**Runtime.** Feito em `external/ds3_src/bb-android` (Bloodborne-Android @1600cc0).

- Foram aplicados em ordem só os patches DS3 de núcleo: 0001–0006 (s10/arena) e 0101–0107 (import binding, HLE
  gaps, GNM gaps, game profile, query home, draw index multi-instanced, savedata). Os 13 aplicaram limpos.
- Isolados, só 36 dos 313 patches aplicam na pin. A série linear não foi tentada, conforme combinado.
- `build_bionic_deps.sh` levou 90 s: ffmpeg, OpenSSL, protobuf, SDL3, fmt, zydis etc. com o NDK r29.
- Os cabeçalhos (magic_enum, robin-map, VMA, Boost 1.92) foram instalados em `external/ds3_src/hdr/usr`.
- `build_bionic.sh` levou 61 s e passou no `check_bionic_symbols.sh`.
- Só o `ps4-pkg-tool` de Android falhou: 1 hunk do patch do bb-android não casa com o 45baeda. É contornável com
  o patch do rebuild tool.

Tamanhos (stripped), em `build/lab/ds3/native/runtime-stripped/`:

| Arquivo | Tamanho | Papel |
|---|---|---|
| `libbbgpu.so` | 29,0 MB | video_core + shader_recompiler do shadPS4 (GNM/GCN → Vulkan), HLE de gnmdriver/videoout/avplayer, loader do driver Vulkan |
| `libbbnet20.so` | 9,2 MB | online (shadNet). Dispensável |
| `libc++_shared.so` | 1,4 MB | NDK r29 |
| `libbloodframe.so` | 1,1 MB | LSFG. Dispensável |
| `bb-probe` | 0,44 MB | executável do processo do jogo (HLE kernel/pad/áudio/arquivos/savedata, `src/runtime_*.c`) |
| `bb-texpack`, `bb-prepare` | 0,44 / 0,35 MB | pacote de texturas; construtor da imagem do jogo |
| `libbbcpu.so` | 0,10 MB | motor AOT (dispatch das units do `libbbaot.so`) |
| **Total** | **41 MB** (tar.gz 18 MB; sem net e LSFG, 13,5 MB) | |

**Recompilador de celular** (`arm64/build.sh android`).

- LLVM e LLD 23.1.5 só com o alvo AArch64, compilados do código-fonte com o NDK r29, mais o bb-recomp bionic: cerca
  de 2,5 min no total.
- A 1ª tentativa falhou: o CMake 4 varreu o `std.cc` do libstdc++ do host. Na 2ª deu certo, depois de pôr
  `CMAKE_CXX_SCAN_FOR_MODULES=OFF` no `CMakeLists.txt` do clone de laboratório.
- Resultado: `libbbrecomp.so` com **50 MB stripped** (21 MB gz, 13 MB xz), PIE, dependendo só de
  libc/libm/libdl.
- Junto vai o `bundle/` de 0,6 MB (stub do libbbcpu, libm de link, builtins, helpers).
- O empacotamento final (`package-android.sh`) parou por falta de arquivos de licença do LLVM. É cosmético.

## 2. Roda no PC ou só no aparelho?

**Roda no PC, e roda melhor.**

- O rebuild tool foi feito para os dois lados: Linux, Windows e macOS, e também a versão bionic que o app embute.
  É o mesmo programa e a mesma saída.
- No PC: 70–82 s com 22 threads e cerca de 10 GB de RAM. No celular, o README do DS3 fala em 15–20 min
  (Galaxy S10) e cerca de 4 GB de RAM livre.
- O DS3 Recomp roda no aparelho **por distribuição e conveniência, não por limitação técnica**. O `.so` é obra
  derivada do jogo e não pode ser baixado de lugar nenhum. Gerar no aparelho, a partir do PKG do usuário,
  dispensa o PC.
- O app deles aceita a pasta `aot/` feita no PC. O app do Bloodborne documenta esse caminho, e o do DS3 herda o
  importador.

## 3. O que seria preciso para `SoulsGame.DS3` + `Ds3GameActivity` no Bonfire

### 3.1 Peças nativas (no APK, todas sem código ou dados do jogo)

| Peça | Origem | Tamanho (stripped) | Observação |
|---|---|---|---|
| `libbbgpu.so`, `libbbcpu.so`, `libc++_shared.so` | Bloodborne-Android `gpu/`, `cpu/` + patches DS3 | 30,5 MB | renderer e motor AOT |
| `bb-probe` → `libbbprobe.so` | `src/probe.c` + `src/runtime_*.c` | 0,4 MB | processo do jogo |
| `bb-prepare` → `libbbprepare.so` | `tools/android/prepare` | 0,35 MB | monta a imagem (eboot + libc.prx + libSceFios2.prx) |
| `ps4-pkg-tool` → `libps4pkg.so` | ps4-pkg-tools @45baeda | ~3 MB | instalar a partir do PKG |
| `libbbrecomp.so` + `bundle/` + catálogo e dados DS3 | rebuild tool + `ds3-recomp/data` | 51 MB | recompilar no aparelho (opcional se o usuário trouxer o `aot/` do PC) |
| `libbbpresent.so` + Java `BbPresent`/`AudioBridge`/`PadBridge` | `tools/android/frontend` | <0,1 MB + ~320 linhas | quadros via AHardwareBuffer/ASurfaceControl, áudio por FIFO, pad por arquivo |
| Turnip | o Bonfire já gerencia drivers | — | o runtime carrega via `BB_VULKAN_DRIVER` (dlopen) |

Estimativa de tamanho:

- **+85–95 MB descomprimidos** no aparelho e **+30–35 MB no APK**.
- Sem online e LSFG. Sem o recompilador no celular: cerca de +35 MB descomprimidos e +14 MB no APK.

### 3.2 Arquitetura e processo

- O jogo roda num **processo nativo separado** (`bb-probe`), com a memória do convidado em endereços fixos
  (imagem em `0x2b00000000`).
- A comunicação com a Activity passa por:
  - socket UNIX (`BB_PRESENT_SOCKET`), para os quadros;
  - FIFO (`BB_AUDIO_FIFO`), para o áudio;
  - arquivo (`BB_PAD_FILE`), para o pad.
- A configuração é feita por cerca de 100 variáveis `BB_*`, montadas pelo `run-bionic.sh` (572 linhas). Isso teria
  de virar Kotlin.
- `Ds3GameActivity` (processo `:ds3`) segura a Surface e o servidor de present, e lança o `libbbprobe.so` com
  `ProcessBuilder`. É o modelo do app deles, e é diferente do DS1/DS2 do Bonfire, que rodam dentro do processo
  `:game`.
- **targetSdk.** O app deles usa targetSdk 28 justamente para executar binários a partir de `files/`. O Bonfire é
  35, e a partir da API 29 há W^X: exec a partir do diretório de dados é proibido.
  - Saída: empacotar todos os executáveis como `lib*.so` em `jniLibs`. O Bonfire já usa
    `useLegacyPackaging=true` e `extractNativeLibs=true`, então o `nativeLibraryDir` é executável; o deles já
    faz isso com o `libbbrecomp.so`.
  - O `libbbaot.so` gerado fica em `files/` (interno: o armazenamento externo é `noexec`) e é carregado por
    `dlopen`, como o Bonfire já faz com o Turnip. Melhor deixá-lo somente leitura (0444).
- **libc++_shared.** O Bonfire usa NDK r28 com c++_shared; o runtime usa r29. Ou se alinha o NDK, ou o runtime fica
  com o próprio `LD_LIBRARY_PATH` (renomeando a lib). Como é outro processo, isso é viável.
- **Licenças.**
  - Bloodborne-Android é GPL-2.0-or-later; rebuild tool e ds3-recomp são GPL-3.0-or-later. Os dois são compatíveis
    com o Bonfire, que é GPL-3.0.
  - O rebuild tool tem termos adicionais (seção 7):
    - manter o aviso "About" com o nome de ducvd89 e o repositório;
    - marcar a versão como modificada;
    - não usar o nome "Bloodborne Android Rebuild Tool".

### 3.3 Onde fica o código do jogo (nunca no APK)

1. O usuário escolhe o **PKG base CUSA07439 1.00**. O PKG 1.03 é ignorado ou recusado (ver bloqueio B2).
2. O `libps4pkg.so` extrai cerca de **22 GB** para a pasta do jogo (armazenamento do app ou SD). Durante a
   instalação são cerca de 45 GB, PKG mais extração.
3. O `libbbprepare.so` monta a imagem.
4. O `libbbrecomp.so` gera o `files/ds3/aot/libbbaot.so` (cerca de 122 MB) e o `.json`. O trabalho temporário
   ocupa uns 1 GB.
5. Alternativa: o usuário roda o `bb-recomp` no PC (é o fluxo deste relatório) e copia a pasta `aot/`.
6. O app confere a `image_hash` (`2d68d980db99570d`), a ABI (2) e o sha256 antes de carregar.

## 4. Esforço e bloqueios

### Bloqueios concretos

- **B1. Árvore do runtime DS3.**
  - Só o núcleo (0001–0107) aplica em ordem. Os outros cerca de 300 patches (renderer, desempenho, fps, HUD,
    presets por Adreno, idioma, instalação por PKG, build no celular) não formam série linear.
  - Sem eles, não se sabe se o jogo passa do boot: há correções de crash depois do 0107 (0110, 0111, 0143…).
  - Melhor caminho: pedir ao autor (Lazaer-YZY) a árvore final ou uma branch linear.
- **B2. Versão.**
  - Todos os dados do DS3 Recomp servem só para o eboot 1.00 (hash `2d68d980db99570d`): catálogo, 31 entradas
    extras, 4.279 linhas de hot order, 2.930 sítios de guard e cerca de 100 endereços nos patches do runtime.
  - O 1.03 do usuário desloca tudo, e o recompilador não detecta o erro.
  - O Bonfire teria de usar só o PKG base, ou portar todos esses endereços para o 1.03 (trabalho de semanas e
    sem referência para validar).
- **B3. Perfil PGO.** O `q233t.profdata` do build v0.2 não está no repositório, só dentro do APK deles. Sem ele o
  código sai sem PGO; o efeito no fps não foi medido.
- **B4. GPU.** Só testado em Adreno com Turnip. Mali não funciona nem no Bloodborne-Android. Os aparelhos Mali da
  bancada ficam de fora.
- **B5. RAM e disco.** No aparelho a recompilação pede cerca de 4 GB de RAM livre. O jogo foi validado em 12 GB. A
  instalação pede cerca de 45 GB livres.
- **B6. Validação em aparelho.** Feita depois, no Odin 3 (seção 5): dá boot e joga a cerca de 14 FPS. O que falta
  agora é desempenho e resolução.

### Estimativa honesta

| Etapa | Esforço |
|---|---|
| Árvore DS3 que dê boot e jogue em Adreno (B1), se o autor não publicar a árvore | 2–4 semanas, risco alto |
| Ditto, com a árvore final do autor | 2–4 dias |
| Integração no Bonfire: `SoulsGame.DS3`, `Ds3GameActivity`, lançamento do processo, present/áudio/pad, `run-bionic.sh` → Kotlin, Turnip | 1–2 semanas |
| Instalação por PKG e recompilação no aparelho (serviço em primeiro plano, progresso, retomada) ou import do `aot/` do PC | 1 semana (import do PC: 2 dias) |
| Suporte ao 1.03 (B2) | 2+ semanas, só se for indispensável |
| Mali | indefinido (o upstream não suporta) |

**Total realista:** 4–7 semanas até DS3 jogável num Adreno dentro do Bonfire, sem 1.03 e sem Mali. Com a árvore do
autor, cerca de 2–3 semanas.

**Recomendação:**

- manter o chip que abre o app deles (estado atual);
- pedir a árvore linear ao autor;
- se for embutir, começar pelo caminho "aot/ feito no PC + runtime do núcleo" para descobrir cedo se dá boot.

## 5. Teste de boot no Odin 3 (2026-12-10, autorizado só nesse aparelho)

**Resultado: o DS3 1.00 chega ao jogo no Odin 3.** Foi usado o caminho "aot/ feito no PC + runtime do núcleo". O
jogo passou por tela título, menu, criação de personagem, filme de abertura e cutscene, e chegou ao **Cemitério
das Cinzas com HUD, controlável**.

- Cerca de **14,4 FPS estáveis** em cena 1080p nativa.
- O 0110 precisou entrar no runtime: com só o núcleo, o carregamento da área abortava.
- Sem crash e sem *AOT miss* em cerca de 5 min de jogo; 0 shaders com falha.

### Montagem (headless, sem APK)

- Aparelho: Odin 3 (`192.168.1.247:5555`), Adreno 830, Android 15. Driver **Turnip T30** do Bonfire
  (`tools/drivers/t30_unpacked/vulkan.purple.so`), carregado pelo `vk_driver_loader` via HAL `HMI`.
- Tudo foi para `/data/local/tmp/ds3lab/` e rodou pelo `adb shell` com o `run-bionic.sh` original
  (`FXD_FILES=/data/local/tmp/ds3lab`, `BB_GAME_DIR=…/game/CUSA07439`). O driver foi definido no
  `bbport/bionic-local.sh` (`BB_VULKAN_DRIVER`).
- Jogo copiado: tudo menos `dvdroot_ps4/map/m*` (7,3 GB em 34 s, por tar via `adb exec-in`, ~200 MB/s). Depois
  entraram só `map/m40` e `map/m40_00_00_00` (0,9 GB) para o Cemitério.
- `libbbaot.so` usado: `aot-1.00-app` (catálogo `359c5ddab7be88da`, ABI 2).
- **Apresentação sem Activity.** Escrevi `odin/present_sink.c`, um servidor do protocolo AHB v3 (`bb_present_proto.h`)
  que faz o papel do `libbbpresent`:
  - responde ao HELLO, recebe os AHardwareBuffers e devolve RELEASE na hora;
  - mede o FPS e despeja quadros em RGBA sob demanda (`odin/ctl.sh shot`).
- Controle: tokens no `BB_PAD_FILE` (`cross`, `down`, `ly=0`…), via `odin/ctl.sh press`.
- Nome do personagem: resposta escrita em `ime.request.result` (o mesmo protocolo do app).

### Linha do tempo

1. **Runtime só com o núcleo (0001–0006, 0101–0107).**
   - O jogo carrega o `.so`: 146.817 units, verificação da imagem em 53 ms.
   - Imports: 853 usados, 3 sem resolver (`__elf_phdr_match_addr`, `__pthread_cxa_finalize`, `sigreturn`, de
     libc.prx). Nenhum foi chamado.
   - Vulkan sobe no Turnip, e a sonda de UMA/dma-buf passa.
   - Primeiro quadro 0,5 s após conectar ao present. **Tela título a 30 FPS** em cerca de 30 s.
   - Menu (Offline, "App ver. 1.11"), New Game, brilho, câmera, filme de abertura (AvPlayer ok) e criação de
     personagem funcionaram.
   - Ao confirmar o personagem, o carregamento do Cemitério **abortou**:
     ```
     GPU [Debug] <Critical> vk_scheduler.h:871 ReserveRecordData: Assertion Failed!
     STOP: GPU library assertion failed (see GPU log above)
     ```
2. **Runtime + 0108, 0110, 0112.** São patches DS3 que aplicam em ordem sobre o núcleo (0109 e 0111 não aplicam).
   O **0110 (ds3-oversized-record-data)** é exatamente a correção desse assert.
   - Rebuild em 47 s; troquei `libbbgpu.so` e `bb-probe`.
   - O save criado antes persistiu ("Continue" no menu).
   - Com o Continue, o carregamento passou:
     ```
     Runtime: buffer copy of 723 regions (16 KiB) recorded as 2 commands (the largest so far)
     Runtime: buffer copy of 1346 regions (31 KiB) recorded as 2 commands (the largest so far)
     ```
     Vieram a cutscene do despertar e o **controle do personagem no Cemitério das Cinzas**: HUD, Estus 3; andou
     para frente com o analógico.

### Desempenho

- **14,1–15,4 FPS** na cutscene e no jogo (o overlay mostra 69 ms por quadro). Menus e título a 30 FPS (60 na
  abertura).
- O `bb-probe` usa cerca de 125% de CPU (de 800%), com a GPU a 1,05 GHz. Provavelmente o limite é a GPU.
- Motivos prováveis:
  - a cena roda em 1080p nativa: o runtime do núcleo não tem o `DS3_SCENE_RES`, que usa a variante
    `ds3:scene=960x540` já compilada no `.so`;
  - faltam os patches de desempenho do DS3 Recomp (render pass cuts, culling, pass merging…, 0113–0481).
- A referência deles é 30 FPS a 960x540 no Thor.

### O que ficou provado e o próximo bloqueio

- **Provado:**
  - o `.so` recompilado no PC roda no aparelho;
  - o runtime do núcleo, com **0108/0110/0112**, leva o DS3 até o jogo;
  - o processo do jogo roda sem Activity. Para o Bonfire, isso quer dizer que a `Ds3GameActivity` só precisa
    servir o socket de present, o FIFO de áudio, o arquivo do pad e o do IME.
- **Próximo bloqueio: desempenho e resolução.** Os patches de resolução (`DS3_SCENE_RES`, 0127/0134/0135/0137) e de
  desempenho estão na parte não linear da série (B1). Sem eles fica em ~14 FPS. É o primeiro grupo a portar à mão.
- **Não testado:**
  - áudio (sem FIFO no headless);
  - sessões longas (mais de 5 min), outras áreas, Activity real com SurfaceControl, toque, Mali.

### Limpeza

- `/data/local/tmp/ds3lab` foi apagado. O espaço livre voltou a 36.735.852 KB (antes: 36.726.084).
- Nenhum APK instalado. Nada do Bonfire tocado. Nenhum outro aparelho usado.
- No PC ficaram `odin/` (fonte e binário do sink, `ctl.sh`, logs `game1/2_crash/3.log`, `sink2.log`, capturas em
  `odin/shots/`) e `native/runtime2/` (runtime com 0108/0110/0112, stripped). O clone `external/ds3_src/bb-android`
  agora tem 0001–0006, 0101–0108, 0110 e 0112 aplicados.

## Caminhos

| O quê | Onde |
|---|---|
| Extração base 1.00 / patch 1.03 | `build/lab/ds3/pkg/base/CUSA07439`, `build/lab/ds3/pkg/patch/CUSA07439` |
| Jogo mesclado 1.03 (reflink) | `build/lab/ds3/game/CUSA07439-1.03` |
| ARM64 1.00 (DS3) | `build/lab/ds3/aot-1.00/aot/libbbaot.{so,json}`; `.bbwork/` com `eboot.elf`, `data/boot-linked.bin`, `compile.txt` |
| ARM64 1.00 (igual ao app v0.2, sem PGO) | `build/lab/ds3/aot-1.00-app/aot/` |
| ARM64 1.03 (sem variantes) | `build/lab/ds3/aot-1.03/aot/` (+ `.bbwork`) |
| Catálogo igual ao do app | `build/lab/ds3/catalog-app/` |
| Runtime Android stripped / recompilador de celular | `build/lab/ds3/native/runtime-stripped/`, `build/lab/ds3/native/libbbrecomp.so` |
| Logs | `build/lab/ds3/logs/` |
| Ferramentas | `external/ds3_src/rebuild-tool` (`out/recomp-build/bb-recomp`, `out/host/pkg-tool/ps4-pkg-tool`), `external/ds3_src/bb-android` (núcleo DS3 aplicado; deps em `.local-deps/android/bionic-prefix`), `external/ds3_src/hdr/usr` |

O que foi apagado: builds intermediários do LLVM de Android (3,2 GB), fontes e builds do Boost e das deps bionic,
shards `.o`, a saída errada do teste 1.03 + catálogo 1.00, e `build/tmp`.

Os arquivos em `build/lab/ds3/aot-*` e `pkg/` são derivados do jogo: não distribuir.
