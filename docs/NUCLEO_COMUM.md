# Núcleo comum dos ports de Xbox 360

O que um port novo herda do Bonfire, o que tem de fornecer e como provar que não quebrou os outros.

## As quatro camadas

| Camada | Onde fica | Regra |
|---|---|---|
| Renderizador e runtime | `external/rexglue-sdk` | Não conhece jogo nenhum. Hash de shader, pitch ou base fixos só entram pelo perfil do título. |
| Perfil por jogo | `src/system/title_profile.cpp`, no SDK | Lista os atalhos medidos em cada Title ID e o layout das tiles. Jogo fora da lista roda sem atalho nenhum. |
| Perfil por GPU e driver | `GameConfig.kt` (`toToml`) | Decide pela GPU e pelo driver, nunca pelo jogo. O perfil do título vale depois e só desliga. |
| Ganchos do jogo | `src/<jogo>_*.cpp` | Endereços do executável, com o Title ID escrito no topo do arquivo. |

## Começar um port

1. Gere o código com `tools/codegen.sh` e abra sem perfil. A imagem tem de estar certa **antes** de ligar qualquer atalho.
2. Acrescente o Title ID ao perfil com um atalho por vez. Cada um precisa de três rodadas alternadas e de imagem igual.
3. Grave uma captura `.dfc` de 3 quadros por cena (menu do jogo > captura) e aceite a referência com
   `tools/dfc_replay/run.py --aceitar`, depois de olhar a imagem.
4. Passe o teste de fumaça: `tools/smoke_game.py`.

## O que rodar a cada mudança do renderizador

| Comando | O que pega | Aparelho |
|---|---|---|
| `tools/dfc_replay/run.py --todas` | Imagem diferente da referência, com e sem `VK_KHR_dynamic_rendering` | Não |
| `tools/check-sdk-commit.py` | Commit do SDK que não compila sozinho | Não |
| `tools/verify-sdk-patches.sh` | Série publicada diferente do SDK usado no APK | Não |
| `tools/xex_code_id/run.sh` | Leitura do XEX | Não |
| `tools/smoke_game.py` | Boot frio e quente, troca de driver, tela apagada, parado e andando, pipelines em falha | Sim |
| `tools/bench_game.py` | Desempenho, sempre em rodadas alternadas | Sim |

## Medir sem se enganar

- Um jogo pode trocar a tela sem desenhar uma imagem nova. O DS1 faz isso quando atrasa. Compare `imagens_novas`, e não só
  `fps`.
- `fps` conta os passos do jogo. No DS1 e no DS2 cada passo avança um tempo fixo, então abaixo de 30 o jogo fica lento.
- As capturas `.dfc`, os `.xsh` e os executáveis têm dados do jogo. Ficam em `build/lab/`, fora do git.

## O que ainda falta

- O SDK continua a ser distribuído como série de patches (`patches/sdk/`). Um repositório só, com branches e tags, depende da
  decisão de publicar o SDK.
- O perfil por jogo é código C++. Só vale virar arquivo quando houver um terceiro título.
