# 18. O que os logs da comunidade mostram (até dezembro de 2026)

Fonte: 243 mensagens e 25 pacotes de log guardados fora do repositório. Aqui não há nome, apelido nem trecho de mensagem
de ninguém. Tudo abaixo é relato ou leitura de log; o que foi reproduzido por nós está dito.

| Sinal | O que o log mostra | Situação |
|---|---|---|
| Chefe do Asilo não dá a chave, cauda do dragão não dá a espada, fogueira sem "subir de nível" | Pacote de tradução e dublagem que traz os arquivos `dvdbnd` inteiros. Ele troca também os parâmetros e scripts do jogo pelos de outra revisão. Sem o pacote o problema some | A fazer: do pacote, usar só textos, vozes e filmes, e avisar na importação |
| Imagem parada no DS1 e no DS2, que anda ao gravar a tela ou abrir a barra de notificações | Adreno 619, Turnip 24.3.4, apresentação em fila de troca (`mailbox`) a 1600×720. Gravar a tela obriga o Android a compor pela GPU | Hipótese: composição direta com giro de 90°. O giro feito pelo jogo (X3) evita esse caminho. Precisa de teste nesse aparelho |
| DS1 de PC com tela preta ou lento | Mesmo usuário, v0.6.2, Adreno | Reproduzido por nós no RP5: em parte das aberturas o driver da Qualcomm apagava a cena, por causa de uma limpeza de altura zero. Corrigido na v0.6.3. A lentidão tem outra causa (FIFO, P12). Pedir confirmação ao usuário |
| DS3 com tela preta | Adreno 735, driver da Qualcomm, com UBWC na apresentação | Sem aparelho igual para reproduzir. Testar os drivers Turnip do APK |
| DS1 que nunca abre | Media ID `53830F53` em seis pessoas; duas jogaram depois de trocar para a `23025213` | Feito na v0.6.3 (X9): recusa com a explicação |
| DS1 que nunca abre | Media ID `32229361` | Outra revisão: o ponto de entrada não existe no código recompilado. Feito (X9) |
| DS2 que nunca abre | Media ID de outra revisão, mesma causa | Feito (X9) |
| DS1 com Media ID `11DACC57` | Só um log, que para cedo demais | Inconclusivo: gera só aviso |
| Cores e faixas erradas em Mali | Versões v0.4.x | Corrigido em versões seguintes |

## O que fazer depois da v0.6.3
1. Pacotes que trocam `dvdbnd` inteiro: o `Ds1BdtOverlayDevice` já sabe juntar só algumas entradas ao arquivo original. Usar o
   mesmo caminho com o pacote do usuário, aceitando `msg/`, fontes, `sound/` e `movie*/` e deixando parâmetros, scripts e mapas.
2. Adreno 619: um APK com o giro ligado por padrão para essa GPU, se a medição no Mi A3 (Adreno 610) não mostrar perda.
