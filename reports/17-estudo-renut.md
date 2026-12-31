# Estudo: ReNut para o Dark Souls 1 e 2 de Xbox 360

Pergunta: o renderizador nativo do Zandatsu (ReNut, `mgr-nx-deko`, GPL-3.0) serve para o Dark Souls, e a que custo?
Nada foi migrado. Os números abaixo saem do código recompilado dos três jogos e dos shaders do disco.

## Resultado

O caminho é viável e o trabalho de achar funções está praticamente resolvido. O que falta é ligar o motor e tratar as
tiles, que o Metal Gear não usa. **O protótipo da tela de título ainda não foi feito**, então não há FPS nem imagem para
decidir a migração.

## Direct3D do XDK

O ReNut intercepta as funções da biblioteca Direct3D ligada dentro do jogo. A versão está no cabeçalho do XEX:

| Jogo | Biblioteca D3D9 |
|---|---|
| Dark Souls 1 | 20764 |
| Metal Gear Rising (Zandatsu) | 21173 |
| Dark Souls 2 | 21256 |

As funções foram comparadas pela forma do código (instrução e registradores, sem os imediatos):

| | DS1 | DS2 |
|---|---|---|
| Funções que o Zandatsu intercepta ou usa como referência (29) | 28 idênticas, 1 a 99% (`Swap`) | 29 idênticas |
| Trecho do Direct3D do Metal Gear com par idêntico (419 funções de 12 ou mais instruções) | 395 | 407 |
| Funções do Direct3D que o jogo chama | 292 | 280 |
| Dessas, com par no Metal Gear | 212 | 199 |
| Sem par e com 6 ou mais instruções | 58 | 61 |

A segunda melhor candidata de cada função ficou sempre longe da primeira, então não há dúvida de identidade.
As funções sem par não precisam todas de hook: o ReNut deixa rodar o código original que só escreve no dispositivo.

Campos da estrutura do dispositivo, pelos pares idênticos e sem nenhum caso ambíguo:

| Faixa de deslocamento no Metal Gear | DS1 | DS2 |
|---|---|---|
| 10368 a 11524 | igual | igual |
| 12224 a 13560 | −24 | igual |
| 13600 a 24596 | −16 | igual |
| 24848 a 25924 | igual | igual |

Das 58 constantes que o ReNut usa nessa faixa, 8 não aparecem nas funções pareadas e precisam ser conferidas à mão.

## Shaders

| | DS1 | DS2 |
|---|---|---|
| Shaders únicos encontrados | 1.600 (1.367 de pixel, 233 de vértice) | 1.410 (1.289 e 121) |
| Traduzidos pelo XenosRecomp do Zandatsu | todos, com uma linha mudada | todos menos 16 |

- DS1: o tradutor declarava 10 interpoladores (corte feito para o Mali) e o jogo usa 11. Com 11 são 44 componentes, dentro
  do limite de 64 do Mali. O resultado comprimido tem 2,3 MB.
- DS2: há duas causas nas mensagens de erro, busca de textura com máscara de escrita vazia e entrada de vértice sem posição
  fixa. As duas parecem correções pequenas no tradutor, mas não foram feitas.
- "Traduzido" quer dizer que compilou para SPIR-V. A imagem não foi comparada.
- Os shaders vêm dos arquivos do jogo. Se o caminho avançar, a tradução tem de ser feita no aparelho ou o resultado tem de
  ficar fora do APK público.

## Tiles e profundidade

- O DS1 desenha em 3 tiles com MSAA 2x. `BeginTiling` é `0x8269CB00` e `EndTiling` é `0x8269CF38`.
- O ReNut não emula a EDRAM: entre `BeginTiling` e `EndTiling` ele usa alvos do tamanho da tela inteira. É o mesmo ganho que
  o R5 busca hoje no caminho emulado, sem os atalhos.
- O hook de `BeginTiling` existe no código, mas não está ligado no Metal Gear e limpa a profundidade sempre com 0,
  ignorando o parâmetro. A função original do DS1 guarda e usa esse parâmetro. Falta ver que valor o jogo passa.
- Predicação de command buffers existe no motor e não foi exercitada pelo Metal Gear no Android.

## Esforço

O motor tem cerca de 35 mil linhas, das quais a parte presa ao jogo é pequena:

1. Tabela de endereços e deslocamentos por jogo no lugar das constantes fixas.
2. Ligar `BeginTiling`, `EndTiling` e predicação, com MSAA 2x.
3. Glue com o Bonfire: janela, troca de quadros, HUD, resolução, driver alternativo (615 linhas no Zandatsu).
4. Correções do tradutor para o DS2.
5. Validar a imagem cena a cena. É a parte maior e sem previsão: sombras, neblina, luz e partículas do Dark Souls nunca
   passaram por esse renderizador.

Ganho a esperar, pelo que o Zandatsu mediu no RG Cube: GPU 2,4 vezes mais rápida, mas só 20% mais FPS porque a CPU virou o
limite. Pela mesma conta, quem mais deve ganhar é o
Mi A3, onde a GPU é o gargalo; isso é expectativa, não medida.

## Como repetir

Os scripts são de laboratório e ficam fora do git, em `build/lab/renut/` (`match.py`, `hooks.py`, `imm.py`, `offs.py`,
`dump.py`, `dump2.py`). A ideia de comparar pela forma vem de `tools/d3d_match.py` do `mgr-nx-deko`.

## Primeira execução em aparelho (2026-12-31, RP5, APK de laboratório `renut-a`)

- Com o driver do sistema da Adreno 650 (Vulkan 1.1, 4 conjuntos de descritores, sem `shaderInt64`) o renderizador nativo não
  liga: a verificação recusa e o jogo segue no caminho Xenos, que é o comportamento desejado. **Nada do nativo foi medido nessa
  rodada.**
- Consequência: nas Adreno 6xx o nativo depende do Turnip. Repetição com o Turnip v27.0.0-R3, que já vem no APK, na fila.
- Com o Turnip v27.0.0-R3 o nativo liga nos dois jogos no RP5. **Sem imagem ainda.**
  - DS2: chega ao mundo com a tela preta e depois branca, com 0 desenhos executados de cerca de 520 pedidos por quadro. O
    renderizador não conhecia a descrição de vértices: os dois jogos a montam por `XGSetVertexDeclaration` (DS1 `0x82686318`, DS2
    `0x829DFB10`), sem passar por `CreateVertexDeclaration`, que era a função capturada. Corrigido no `renut-b`, a testar.
  - DS1: para na abertura, antes do primeiro quadro, sem erro no log. Em aberto.
  - Os 30 FPS e o relógio baixo dessa rodada não valem como medida: a GPU quase não desenhou.
