# Dark Souls 1 & 2 — Port Xbox 360 para Android (Roadmap e Estado Atual)

## 1. Entradas Fixadas (XEX extraídos)

| Jogo | Disco / Fonte | Executável | Tamanho | Title ID | Media ID | SHA-1 |
|---|---|---|---|---|---|---|
| **Dark Souls** | Dark Souls (USA) (En,Fr,Es) (Rev 1) | `assets/ds1/default.xex` | 18.530.304 B | `4E4D083A` | `23025213` | `50a6d16f479a75edc28fbd01c0324f7876d50c70` |
| **Dark Souls II** | Scholar of the First Sin (USA) (Disc 1) | `assets/ds2/Default.xex` | 22.167.552 B | `465307E4` | `458B3E06` | `a3e7f5f4970e13d5b5d25f947e393a04afe49449` |

### Estrutura de arquivos dos jogos
- **Dark Souls 1 (`assets/ds1/`)**: `default.xex`, `dvdbnd0.bdt/.bhd5` (~3,1 GB), `dvdbnd1.bdt/.bhd5`, `moveu/`, `movna/` (`frpg_opening.wmv`, `frpg_title.wmv`), `nxeart`.
- **Dark Souls II (`assets/ds2/`)**: `Default.xex`, `GameData1.bdt/.bhd` (~2,7 GB), `GameData2.bdt/.bhd` (~2,3 GB), `font/`, `movie/`, `param/`, `regulation.bnd.dcx`, `sfx/`, `shader/`, `sound/`.

## 2. Base Reaproveitada dos Ports Xbox 360
- **SDK**: ReXGlue v0.10.0 (`iExplosiveRage/rexglue-sdk`, commit `465f9ef502`) + série completa de **193 patches Android** copiados de `ProjectSwordMan/patches/` (0000–0193) + `patches/renut/`.
- **Launcher Fogueira (`app/`)**:
  - Tela inicial 100% fiel à proposta `Fogueira.dc.html` (split DS1/DS2 com artes originais, transição de brilho/saturação/zoom, divisória de brasa, halo pulsante da fogueira, espada espiral inclinada em -6°, brasas animadas, fontes Cinzel + Cormorant Garamond, menu `INICIAR · CONFIGURAÇÕES · SAIR`, suporte a D-Pad/L1/R1).
  - Configurações completas dual-game (DS1 e DS2 independentes): Jogos & Importador ISO/Pasta, Gráficos & Perfis por GPU, Controles + Editor de Layout + Mapeador de Gamepad, Drivers Vulkan (Turnip/RADV/PanVK com download direto do GitHub), Sistema (Tema Fogueira/Material You, Idioma PT/EN/ES, Backup/Restore de Saves, Exportação de Logs), Depuração (logs GPU, captura `.dfc` para `Optxbox`, otimizações Xenos) e Sobre.

## 3. Próximas Etapas do Port Nativo
1. **SDK no projeto**: rodar `tools/setup-sdk.sh` (ou compartilhar/vincular o clone `external/rexglue-sdk` já com os 193 patches aplicados).
2. **Codegen inicial DS1 e DS2**: executar `bash tools/codegen.sh ds1` (e depois `ds2`) com `--scan_data_function_pointers` para gerar `generated/ds1/` e `generated/ds2/`.
3. **Camada C++ Android (`app/src/main/cpp/`)**:
   - Criar `CMakeLists.txt` dual-game (padrão `DragonFury`: `libmain.so` carregador + `libgame_ds1.so` e `libgame_ds2.so` encriptados via `tools/pack-libgame.py` com a chave do respectivo `default.xex`).
   - Integrar `GameActivity.java` (estendendo `SDLActivity`), `GameOverlay.kt`, `TouchControlsView.kt` (com o layout Dark Souls já pronto em `ControlModel.kt`) e `InGameMenu.kt`.
4. **Primeiro boot & coleta de indiretas**:
   - Rodar com `DBZ3_COLLECT_UNREGISTERED=1`, coletar funções faltantes em `ds1_overrides.toml` e `ds2_overrides.toml` até chegar ao menu principal e gameplay.
5. **Medição e otimização (`Optxbox`)**:
   - Capturar frames `.dfc` nos aparelhos de teste (Odin 3, Poco X6 Pro, Mi A3), analisar passes/shaders via `python3 -m optxbox` e adicionar toggles específicos de efeitos de DS1/DS2 na launcher conforme validados!
