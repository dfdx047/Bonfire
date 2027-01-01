<p align="center">
  <img src="docs/images/banner.jpg" alt="Bonfire" width="100%">
</p>

<p align="center">
  <a href="https://github.com/dfdx047/Bonfire/releases"><img src="https://img.shields.io/github/v/release/dfdx047/Bonfire?include_prereleases&style=for-the-badge&label=download&color=E8822A&logo=android&logoColor=white" alt="Download"></a>
  <a href="https://github.com/dfdx047/Bonfire/releases"><img src="https://img.shields.io/github/downloads/dfdx047/Bonfire/total?style=for-the-badge&color=3A2414&label=downloads" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 11+">
  <img src="https://img.shields.io/badge/arm64-ARMv8.0%2B-555?style=for-the-badge" alt="arm64">
  <img src="https://img.shields.io/badge/GPU-Adreno%20%7C%20Turnip%20%7C%20Mali-8A5A2B?style=for-the-badge&logo=vulkan&logoColor=white" alt="GPU">
</p>

<p align="center">
  <a href="https://ko-fi.com/dfdx047"><img alt="Ko-fi" src="https://img.shields.io/badge/Ko--fi-dfdx047-dda05a?style=flat-square&logo=ko-fi&logoColor=white"></a>
  <a href="https://www.youtube.com/@DFDX47"><img alt="YouTube" src="https://img.shields.io/badge/YouTube-DFDX47-c4302b?style=flat-square&logo=youtube&logoColor=white"></a>
  <a href="https://discord.gg/nXSANX9V6k"><img alt="Discord" src="https://img.shields.io/badge/Discord-DFD-5865F2?style=flat-square&logo=discord&logoColor=white"></a>
</p>

<p align="center">
  <a href="README.md">English</a> · <b>Português</b> · <a href="README.es.md">Español</a>
  <br>
  <a href="CHANGELOG.pt-BR.md">Changelog</a> · <a href="#roadmap">Roadmap</a> · <a href="https://github.com/dfdx047/Bonfire/releases">Releases</a>
</p>

O **Bonfire** roda quatro versões de Dark Souls nativamente no Android, num launcher só:

| Jogo | Versão de origem | Como roda |
|---|---|---|
| **Dark Souls** | Xbox 360 | PowerPC recompilado estaticamente para ARM64, sobre o [ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk) |
| **Dark Souls II: Scholar of the First Sin** | Xbox 360 | o mesmo |
| **Dark Souls: Prepare to Die Edition** | PC | x86 recompilado estaticamente para ARM64, com DXVK |
| **Dark Souls III** | PS4 | x86-64 traduzido antes para ARM64 (AOT), com runtime próprio |

Não há CPU emulada: o código de cada jogo já vai compilado para ARM64. A imagem sai em Vulkan (driver do sistema, Turnip
ou PanVK), com um launcher feito para celulares e portáteis, controles na tela feitos para estes jogos, suporte a
controle, upscalers e geração de quadros.

> [!IMPORTANT]
> Projeto de fã, sem ligação com a FromSoftware ou a Bandai Namco. Todas as marcas pertencem aos seus donos.
> **O app não traz nenhum arquivo dos jogos.** Você precisa da sua própria cópia legal de cada jogo, importada pelo
> launcher.

## Imagens

<p align="center">
  <img src="docs/images/launcher.jpg" width="24%" alt="Launcher">
  <img src="docs/images/launcher_settings.jpg" width="24%" alt="Configurações do launcher">
  <img src="docs/images/launcher_ptbr_overlay.jpg" width="24%" alt="Seletor de idioma e overlay PT-BR/dublagem">
</p>

<p align="center">
  <img src="docs/images/ds1_ptbr_overlay.jpg" width="49%" alt="DS1 rodando com overlay de tradução + dublagem PT-BR">
  <img src="docs/images/ds2_poco_720p_v045.jpg" width="49%" alt="DS2 SotFS a 720p no Poco X6 Pro (v0.4.5)">
  <img src="docs/images/ds1_poco_720p.jpg" width="49%" alt="DS1 a 720p no Poco X6 Pro, controles na tela">
  <img src="docs/images/ds2_poco_720p.jpg" width="49%" alt="DS2 SotFS a 720p no Poco X6 Pro, esticado">
  <img src="docs/images/ds1_poco_540p_fsr.jpg" width="49%" alt="DS1 a 540p com FSR 1 + FXAA">
  <img src="docs/images/ds2_poco_540p.jpg" width="49%" alt="DS2 SotFS a 540p, Things Betwixt">
  <img src="docs/images/ds1_rgcube_540p.jpg" width="49%" alt="DS1 a 540p no Anbernic RG Cube">
  <img src="docs/images/ds1_mia3.jpg" width="49%" alt="DS1 no Xiaomi Mi A3">
</p>
<p align="center"><sub>Poco X6 Pro (Mali-G615), Anbernic RG Cube (Mali-G57) e Xiaomi Mi A3 (Adreno 610). O overlay mostra FPS do jogo, tempo de quadro, tempo de GPU/CPU, resolução de render e de saída e o upscaler.</sub></p>

## Recursos

- **Código nativo, sem emulação de CPU** nos quatro jogos.
- **Um launcher para os quatro jogos** ("Fogueira"), em português, inglês e espanhol: importação dos jogos (pasta, ISO,
  XEX e instalador do Disco 2 / DLC do DS2), seletor de idioma por jogo, **overlay à parte para tradução e dublagem**
  (importe ZIP ou pasta sem alterar os arquivos originais do jogo), configurações por jogo, backup/restauração de
  saves, conquistas, música no launcher e navegação completa por controle.
- **Controles na tela** feitos para estes jogos (ataque, defesa, aparar, esquiva, Estus, mira), um layout minimalista
  que troca sozinho entre menus e combate, e editor de posição e tamanho dentro do jogo.
- **Resolução**: 360p / 540p / 720p (abaixo de 720p o jogo renderiza a 50 % / 75 %), 1440p e 4K.
- **Upscalers e AA**: bilinear, **AMD CAS**, **AMD FSR 1**, FXAA e FXAA Extreme. Proporção: original 16:9 ou esticar.
- **ZeroFG v1.1.0** (geração de quadros, modos *ReallyZero* e *Zero*), com backend de compatibilidade para Mali e
  para o driver Qualcomm do sistema, e suporte a telas de 60, 90 e 120 Hz.
- **Limitador de FPS** no DS2 (30 / 60 / ilimitado). A lógica do DS1 é travada em 30 FPS; use o ZeroFG para 60 na tela.
- **Drivers Vulkan**: driver do sistema, Turnip (Adreno) e PanVK (Mali), com verificação de compatibilidade e volta
  automática para o driver do sistema.
- **Padrões por GPU**: perfil escolhido pela GPU (faixa da Adreno, Mali Valhall, Xclipse) e caminhos específicos da
  Mali (pixel shaders em fp16, render targets R11G11B10, MSAA 2x → 1x, correções de driver).
- **Som em todos os jogos**, com o volume do launcher e silêncio em segundo plano.
- **Resolução dinâmica (DRS)** nos jogos de Xbox 360 e controle de calor no Dark Souls III.
- **Dark Souls III em português do Brasil**, com a troca de idioma na página do jogo, e **atualização 1.03** instalada pelo launcher (`.PKG`).
- **Saves dos quatro jogos**: exportar e importar, com uma pasta sua para cada jogo, cópia automática ao sair, histórico curto no Dark Souls de PC e
  sincronização opcional.
- **Versão certa de cada jogo**: a aba **Jogos** diz a edição, a região e o código da cópia que serve.

## Requisitos

| | |
|---|---|
| Android | 11 ou mais novo (API 30+), 64 bits (arm64-v8a) |
| GPU | Vulkan 1.1: Adreno 610+ (driver do sistema ou Turnip), Mali-G57+ (Valhall). O Dark Souls III pede uma GPU mais forte |
| RAM | 4 GB no mínimo (Mi A3), 8 GB+ recomendado |
| Armazenamento | ~4 GB (DS1) + ~7 GB (DS2 + DLC) + ~4 GB (DS1 de PC) + ~25 GB (DS3) livres |
| Arquivos do jogo | Suas cópias: DS1 de Xbox 360, disco americano Rev 1 (Media ID `23025213`); DS2 Scholar of the First Sin de Xbox 360, americano, disco 1 (Media ID `458B3E06`) e disco 2 (Compatibility Pack); Dark Souls: Prepare to Die Edition de PC, da Steam na última atualização (a Remastered não serve); Dark Souls III: The Fire Fades Edition de PS4, europeu, `CUSA07439` (atualização 1.03 opcional) |

## Instalação

1. Baixe o APK mais novo em [Releases](https://github.com/dfdx047/Bonfire/releases) e instale.
2. Abra o **Bonfire**, vá em **Jogos** e importe cada jogo. O launcher aceita pasta ou ISO (Xbox 360), pasta ou ZIP (PC) e `.PKG` ou pasta (PS4), e diz quando a cópia é de uma revisão que não serve.
3. Escolha um perfil em **Gráficos** (o launcher sugere um para a sua GPU) e toque em **Iniciar**.

> [!NOTE]
> Cada versão instala **direto por cima** da anterior, com os mesmos saves e jogos.

## Desempenho (v0.6.3)

Mesma cena e mesmo save em cada linha (área inicial de cada jogo), 60 s por rodada, com o perfil que o launcher sugere. A coluna
v0.6.2 foi medida na mesma bancada.

| Aparelho | Jogo | v0.6.2 | v0.6.3 |
|---|---|---:|---:|
| Retroid Pocket 5 (Adreno 650) | Dark Souls (Xbox 360), 720p | 24,7 | **30** |
| | Dark Souls II (Xbox 360), 720p | 30 | **30** |
| | Dark Souls (PC) | 41 | **56** |
| RG Cube (Mali-G57) | Dark Souls (Xbox 360), 360p | 16,5 | **30** |
| | Dark Souls II (Xbox 360), 360p | 20,3 | **23–25** |
| | Dark Souls (PC) | 36 | **36** |
| Xiaomi Mi A3 (Adreno 610) | Dark Souls (Xbox 360), 360p | 19,6 | **30** (1) |
| | Dark Souls II (Xbox 360), 360p | 19,9 | **22–24** |
| | Dark Souls (PC) | 5,9 | **11,7** |
| Poco X6 Pro (Mali-G615) | Dark Souls III, 360p | (2) | **29–30** |

(1) Velocidade normal do jogo, com 15 imagens novas por segundo: as outras são intermediárias, feitas pelo próprio jogo quando a GPU não
acompanha. Áreas mais pesadas podem ficar abaixo destes números.

(2) Sem medida comparável da v0.6.2 nesta cena. Medido no Cemitério de Cinza, com o perfil que o launcher escolhe para a Mali. O Dark Souls III pede
uma GPU mais forte que a do Mi A3 e a do RG Cube.

## Roadmap

**Feito**
- [x] Recompilação estática do DS1 e do DS2 SotFS para ARM64, os dois jogos chegando ao gameplay.
- [x] Launcher unificado, 3 idiomas, importação dos jogos, instalador do Disco 2 / DLC do DS2, backup de saves, conquistas.
- [x] Seletor de idioma por jogo e overlay VFS à parte para mods de tradução e dublagem (DS1 e DS2).
- [x] Controles na tela para estes jogos, suporte a controle, menu lateral dentro do jogo.
- [x] Gerenciador de drivers Vulkan (Turnip / PanVK / sistema) com volta automática.
- [x] Resolução abaixo de 1x (360p / 540p), CAS, FSR 1, FXAA.
- [x] Geração de quadros ZeroFG v1.1.0 com backend de compatibilidade para Mali / Qualcomm.
- [x] Otimizações para Mali Valhall (fp16, R11G11B10, MSAA 2x → 1x, atalho `7e3`, correções de driver).
- [x] Listra preta / faixa na borda direita a 540p e 360p corrigidas na Mali e na Adreno.
- [x] Crashes em 1440p / 4K ao carregar o mundo corrigidos na Mali (DS1 e DS2).
- [x] Dark Souls: Prepare to Die Edition (PC) e Dark Souls III (PS4) no mesmo app.
- [x] Aviso de versão nova com as notas nos 3 idiomas e download do APK.
- [x] Dark Souls de PC com som.
- [x] Dark Souls III: atualização 1.03 pelo launcher, português do Brasil e perto de 30 FPS no Poco X6 Pro.
- [x] Exportar e importar saves dos quatro jogos.

**Próximos passos**
- [ ] Dark Souls III: medir mais áreas além do Cemitério de Cinza e corrigir a água sem detalhes no perfil leve.
- [ ] **Renderizador nativo de Direct3D** no DS1 e no DS2 de Xbox 360, sem emular a GPU do console (em estudo).
- [ ] **DS2 a 720p60 em celulares intermediários-topo** (classe Poco X6 Pro): reduzir ainda mais o custo de draw calls / iluminação diferida na GPU e CPU.
- [ ] Corrigir o lado esquerdo cortado no DS2 a 1440p e os detalhes restantes (barra verde no DS1 a 360p, borda escura no DS1 a 720p).
- [ ] Testes em mais aparelhos (Snapdragon 8 Gen 2/3/Elite, Exynos/Xclipse, Tensor).
- [ ] AFRC por hardware na Mali Valhall v10+ (G615 / G715 / G720).
- [ ] Widescreen (mais cena em telas mais largas que 16:9).

## Compilando

O SDK não faz parte deste repositório: o `tools/setup-sdk.sh` baixa o ReXGlue SDK no commit fixado e o
`tools/apply-sdk-patches.sh` aplica os patches Android de [`patches/`](patches). Depois rode o gerador de código uma vez
com os seus próprios `default.xex` (`tools/codegen.sh`) e compile:

```bash
bash tools/setup-sdk.sh
bash tools/codegen.sh            # precisa dos seus arquivos do jogo em assets/
./gradlew assembleDebug -Pds.buildDs2=true
```

Notas técnicas: [docs/TECHNICAL.pt-BR.md](docs/TECHNICAL.pt-BR.md), [PROGRESS.md](PROGRESS.md).

## Créditos

- [ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk) (iExplosiveRage) e o projeto Xenia — runtime, kernel e GPU Xenos.
- Ports Dragon Fury / Dragon Burst / Zandatsu — base Android e trabalho de Mali reaproveitados aqui.
- [darksouls-odin-lite](https://github.com/baey825-gif/darksouls-odin-lite) (baey825-gif, GPL-3.0): motor de som do Dark Souls de PC.
- [ds2-sotfs-recomp](https://github.com/Lazaer-YZY/ds2-sotfs-recomp) (GPL-3.0): esperas da GPU do DS2 e giro da imagem na apresentação.
- [DXVK](https://github.com/doitsujin/dxvk) (zlib): Direct3D do Dark Souls de PC sobre Vulkan.
- AMD FidelityFX (CAS, FSR 1), ZeroFG, libadrenotools, Mesa Turnip e PanVK.

## Como dar crédito

Se você fizer fork, redistribuir ou reutilizar código escrito por **DFD (dfdx047)** no Bonfire, mantenha [LICENSE](LICENSE), [NOTICE](NOTICE), os cabeçalhos de copyright/SPDX nos arquivos de autoria de **DFD (dfdx047)** e a atribuição na tela **Sobre** do app (termo adicional da **Seção 7(b)** da GPLv3 apenas para a parte de DFD (dfdx047) — veja [NOTICE](NOTICE)), creditando **DFD (dfdx047)** ([https://github.com/dfdx047/Bonfire](https://github.com/dfdx047/Bonfire)) junto aos projetos de terceiros.

## Licença

O Bonfire é distribuído sob a **GNU General Public License v3.0** ([LICENSE](LICENSE)). O ReXGlue SDK (BSD-3-Clause, derivado do Xenia), o DXVK (zlib) e os demais componentes de terceiros mantêm as próprias licenças. Código adaptado de ds2-sotfs-recomp / ds3-recomp (GPL-3.0) e de gow3_android_daedalus_fork / tlou-remastered-android (GPL-2.0-or-later) é usado sob GPL-3.0. Nenhum arquivo dos jogos é incluído: é preciso ter a sua própria cópia.

Feito por **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
