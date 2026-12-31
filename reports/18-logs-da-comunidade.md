# 18. O que os logs da comunidade mostram (até dezembro de 2026)

Fonte: 243 mensagens e 25 pacotes de log guardados fora do repositório. Aqui não há nome, apelido nem trecho de mensagem
de ninguém. Tudo abaixo é relato ou leitura de log; o que foi reproduzido por nós está dito.

| Sinal | O que o log mostra | Situação |
|---|---|---|
| Chefe do Asilo não dá a chave, cauda do dragão não dá a espada, fogueira sem "subir de nível" | Pacote de tradução e dublagem que traz os arquivos `dvdbnd` inteiros. Ele troca também os parâmetros e scripts do jogo pelos de outra revisão. Sem o pacote o problema some | Feito para a v0.6.4: do pacote só entram textos, vozes e filmes. Conferido no Mi A3 com um pacote inteiro: 248 pares de bancos de som aceitos, textos em português na tela, 30 FPS e o mesmo menu da fogueira com e sem o pacote. Falta conferir de ouvido as vozes, ver um filme dublado e o aviso de importação na tela |
| Imagem parada no DS1 e no DS2, que anda ao gravar a tela ou abrir a barra de notificações | Adreno 619, Turnip 24.3.4, apresentação em fila de troca (`mailbox`) a 1600×720. Gravar a tela obriga o Android a compor pela GPU | Hipótese: composição direta com giro de 90°. Na v0.6.3 o jogo já faz o giro nas Adreno abaixo da 640 (X3), o que evita esse caminho. Falta o usuário confirmar |
| DS1 de PC com tela preta ou lento | Mesmo usuário, v0.6.2, Adreno | Reproduzido por nós no RP5: em parte das aberturas o driver da Qualcomm apagava a cena, por causa de uma limpeza de altura zero. Corrigido na v0.6.3. A lentidão tem outra causa (FIFO, P12). Pedir confirmação ao usuário |
| DS3 com tela preta | Adreno 735, Turnip v27.0.0-R3 do APK. O jogo entrega 26 quadros por segundo, mas nunca chega ao título: para depois de criar as threads de desenho e não abre a gravação nem o controle, que nos logs bons vêm logo em seguida | Não reproduzido. O limite de 30 FPS e suas opções estão descartados (iguais no RG Cube, que funciona). Diferença que resta: memória unificada, que só a Adreno 7xx usa. Também pode ser arquivo faltando no dump: o usuário trocou de pasta e tinha aplicado a atualização 1.03, que a v0.6.3 já recusa. Pedir teste com o outro driver do APK e com o driver do sistema |
| DS1 que nunca abre | Media ID `53830F53` em seis pessoas; duas jogaram depois de trocar para a `23025213` | Feito na v0.6.3 (X9): recusa com a explicação |
| DS1 que nunca abre | Media ID `32229361` | Outra revisão: o ponto de entrada não existe no código recompilado. Feito (X9) |
| DS2 que nunca abre | Media ID de outra revisão, mesma causa | Feito (X9) |
| DS1 com Media ID `11DACC57` | Só um log, que para cedo demais | Inconclusivo: gera só aviso |
| Cores e faixas erradas em Mali | Versões v0.4.x | Corrigido em versões seguintes |

