# Changelog

[English](CHANGELOG.md) · **Português** · [Español](CHANGELOG.es.md)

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
