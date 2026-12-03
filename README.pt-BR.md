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

O **Bonfire** roda as versões de Xbox 360 do **DS1** e do **DS2: Scholar of the First Sin** nativamente no Android.
O código PowerPC dos jogos foi **recompilado estaticamente** para C++ e compilado para ARM64 sobre o
[ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk): não há CPU emulada, cada jogo roda como uma biblioteca
nativa dentro de um app Android. A imagem sai em Vulkan (driver do sistema da Adreno, Turnip ou Mali), com um
launcher feito para celulares e portáteis, controles na tela feitos para estes jogos, suporte a controle, upscalers
e geração de quadros.

> [!IMPORTANT]
> Projeto de fã, sem ligação com a FromSoftware ou a Bandai Namco. Todas as marcas pertencem aos seus donos.
> **O app não traz nenhum arquivo dos jogos.** Você precisa da sua própria cópia legal dos jogos de Xbox 360 (disco 1
> do DS2 SotFS e, opcionalmente, a DLC Compatibility Pack), importada pelo launcher.

## Imagens

<p align="center">
  <img src="docs/images/launcher.jpg" width="24%" alt="Launcher">
  <img src="docs/images/launcher_settings.jpg" width="24%" alt="Configurações do launcher">
</p>

<p align="center">
  <img src="docs/images/ds1_poco_720p.jpg" width="49%" alt="DS1 a 720p no Poco X6 Pro, controles na tela">
  <img src="docs/images/ds2_poco_720p.jpg" width="49%" alt="DS2 SotFS a 720p no Poco X6 Pro, esticado">
  <img src="docs/images/ds1_poco_540p_fsr.jpg" width="49%" alt="DS1 a 540p com FSR 1 + FXAA">
  <img src="docs/images/ds2_poco_540p.jpg" width="49%" alt="DS2 SotFS a 540p, Things Betwixt">
  <img src="docs/images/ds1_rgcube_540p.jpg" width="49%" alt="DS1 a 540p no Anbernic RG Cube">
  <img src="docs/images/ds1_mia3.jpg" width="49%" alt="DS1 no Xiaomi Mi A3">
</p>
<p align="center"><sub>Poco X6 Pro (Mali-G615), Anbernic RG Cube (Mali-G57) e Xiaomi Mi A3 (Adreno 610). O overlay mostra FPS do jogo, tempo de quadro, tempo de GPU/CPU, resolução de render e de saída e o upscaler.</sub></p>

## Recursos

- **Código nativo, sem emulação de CPU**: recompilação estática (PowerPC → C++23 → ARM64) dos executáveis dos dois jogos.
- **Um launcher para os dois jogos** ("Fogueira"), em português, inglês e espanhol: importação dos jogos (pasta, ISO,
  XEX e instalador da DLC do DS2), configurações por jogo, backup/restauração de saves, conquistas, música no
  launcher e navegação completa por controle.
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

## Requisitos

| | |
|---|---|
| Android | 11 ou mais novo (API 30+), 64 bits (arm64-v8a) |
| GPU | Vulkan: Adreno 6xx+ (driver do sistema ou Turnip), Mali-G57+ (Valhall) |
| RAM | 4 GB no mínimo (Mi A3), 8 GB+ recomendado |
| Armazenamento | ~3 GB (DS1) + ~6 GB (DS2 + DLC) livres |
| Arquivos do jogo | Suas cópias de Xbox 360 (DS1, disco 1 do DS2 SotFS, DLC Compatibility Pack opcional) |

## Instalação

1. Baixe o `Bonfire-v0.4.3.apk` em [Releases](https://github.com/dfdx047/Bonfire/releases) e instale.
2. Abra o **Bonfire**, vá em **Jogos** e importe cada jogo (pasta ou ISO). A DLC do DS2 é importada na mesma tela.
3. Escolha um perfil em **Gráficos** (o launcher sugere um para a sua GPU) e toque em **Iniciar**.

> [!NOTE]
> A 0.4.3 muda o nome do pacote para `com.dfdx047.bonfire`. Ela instala **ao lado** das versões de teste antigas, e
> os arquivos dos jogos agora ficam em `Android/data/com.dfdx047.bonfire/files`. Mova ou importe de novo as pastas
> dos jogos e os saves uma vez.

## Desempenho (v0.4.3)

Medido dentro do jogo (mundo 3D, câmera em movimento) com o benchmark embutido: FPS médio em 5 s e tempo de GPU por quadro.

### Poco X6 Pro (Dimensity 8300 Ultra, Mali-G615 MC6, driver r44p1, Android 16, 120 Hz)

**DS1**

| Resolução | Upscaler / AA | FPS | GPU ms | Observações |
|---|---|---:|---:|---|
| 360p (50 %) | bilinear | **30,0** | 14,5 | estável |
| 540p (75 %) | CAS / bilinear / FSR / FXAA / FXAA Extreme / esticar | **30,0** | 18,4–18,6 | estável, sem artefatos |
| 720p (100 %) | CAS / FSR / FXAA / esticar | **30,0** | 24–27 | estável |
| 720p + ZeroFG ReallyZero | CAS | 27,7 → **~55 na tela** | 21–27 | 0 quadros gerados perdidos |
| 720p + ZeroFG Zero | CAS | 26,4 → **~52 na tela** | 25 | |
| 1440p (2x) | FSR + FXAA | — | — | **fecha ao carregar o mundo** |
| 4K (3x) | FSR | 15,2 | 63 | limitado pela GPU |
| 720p modo seguro de GPU | CAS | 10,6 | 67 | só para depuração |

**DS2 SotFS** (Things Betwixt)

| Resolução | Limite de FPS | FPS | GPU ms | Observações |
|---|---|---:|---:|---|
| 360p (50 %) | 30 / 60 | 29,6 / **39,3** | 23–25 | |
| 540p (75 %) | 30 / 60 / ilimitado | 22,5–29,5 | 31–35 | limitado pela GPU |
| 720p (100 %) | 30 / 60 | **27–28** | 34 | era 23 FPS / 41,5 ms antes da correção de texturas da 0.4.3 |
| 1440p (2x) | 30 / 60 | 7,3–7,8 | 132 | lado esquerdo da imagem cortado |
| 4K (3x) | 30 | — | — | **fecha ao carregar o mundo** |

O áudio teve **0 underruns** em todos os testes. Neste celular o DS2 a 720p é limitado pela GPU (~34 ms) e pela
thread principal da CPU (~26 ms por quadro); 720p60 ainda precisa de trabalho (veja o roadmap).

### Anbernic RG Cube (Unisoc T820, Mali-G57 MC4, Android 13) e Xiaomi Mi A3 (Adreno 610)

O DS1 a 360p, 540p e 720p (otimizado e modo seguro de GPU) foi verificado depois das correções da 0.4.3: a listra
preta vertical e a faixa preta na borda direita sumiram. O DS1 roda a 26–31 FPS no RG Cube a 540p/720p.

## Roadmap

**Feito**
- [x] Recompilação estática do DS1 e do DS2 SotFS para ARM64, os dois jogos chegando ao gameplay.
- [x] Launcher unificado, 3 idiomas, importação dos jogos, instalador da DLC do DS2, backup de saves, conquistas.
- [x] Controles na tela para estes jogos, suporte a controle, menu lateral dentro do jogo.
- [x] Gerenciador de drivers Vulkan (Turnip / PanVK / sistema) com volta automática.
- [x] Resolução abaixo de 1x (360p / 540p), CAS, FSR 1, FXAA.
- [x] Geração de quadros ZeroFG v1.1.0 com backend de compatibilidade para Mali / Qualcomm.
- [x] Otimizações para Mali Valhall (fp16, R11G11B10, MSAA 2x → 1x, correções de driver).
- [x] Listra preta / faixa na borda direita a 540p e 360p corrigidas na Mali e na Adreno.

**Próximos passos**
- [ ] **DS2 a 720p60 em celulares intermediários-topo** (classe Poco X6 Pro): tirar os resolves de memória que sobram
      (~11 ms), atalho resolve → textura para os alvos R11G11B10 e D24S8, os dois passes 1280x720 mais pesados e o
      tempo de CPU da thread principal.
- [ ] Corrigir o fechamento a 1440p / 4K na Mali (buffer grande de resolve escalado sem sparse binding).
- [ ] Corrigir o lado esquerdo cortado no DS2 a 1440p e os detalhes restantes (barra verde no DS1 a 360p, borda escura no DS1 a 720p).
- [ ] AFRC por hardware na Mali Valhall v10+ (G615 / G715 / G720).
- [ ] Testes em mais aparelhos (Snapdragon 8 Gen 2/3/Elite, Exynos/Xclipse, Tensor).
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
- AMD FidelityFX (CAS, FSR 1), ZeroFG, libadrenotools, Mesa Turnip e PanVK.

Feito por **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
