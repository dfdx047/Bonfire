# 03 — DS3: integração no Bonfire

Data: 2026-12-10 · Referência: `Lazaer-YZY/ds3-recomp` (GPL-3.0), PKGs em `~/Downloads/Dark Souls 3 GOTY v1.03/`
(CUSA07439 base + patch 1.03).

## O que é o DS3 Recomp

- É um port do **PS4** (CUSA07439), não de PC ou Xbox. Usa recompilação estática x86-64 → ARM64.
- Base: o Bloodborne-Android do ducvd89 (app, runtime e renderer) e o Bloodborne-android-rebuild-tool (o
  recompilador estático). Os dois vêm do shadPS4.
- A recompilação roda **no próprio aparelho**, uma vez, a partir do PKG do usuário. O APK não leva código do jogo.
- Testado pelo autor só em Adreno + Turnip (AYN Thor).

## Decisão: chip que abre o app, sem embutir (`a2bb89f`)

Tentamos montar o DS3 a partir do código-fonte, para embutir no Bonfire como `SoulsGame.DS3`. Paramos por estes motivos:

1. **A série de patches não é linear.** Em `external/ds3/Bloodborne-Android` (@1600cc0), 124 de 313 patches não
   aplicam em ordem. Alguns casos:
   - o 0113 exige um `sed` de `android:debuggable` que não está no repo;
   - o 0130 depende do 0280.
   - Reconstruir a ordem é trabalho de dias, sem garantia de chegar ao estado do APK publicado.
2. **Runtime e renderer próprios.** O DS3 roda num runtime do shadPS4 (HLE do sistema do PS4 e renderer de PS4 para
   Vulkan). Isso não tem nada em comum com o ReXGlue (Xbox 360) nem com o DFDRecomp + DXVK (PC). Embutir significa
   carregar um segundo motor inteiro no APK do Bonfire, com o próprio processo de recompilação no aparelho.
3. **Tamanho e manutenção.** A cada release deles, seria preciso refazer o porte.

O que foi entregue:

- **Chip "DS3"** na barra de jogos das configurações (ao lado de DS1, DS1 PC e DS2), em `ui/Ds3Entry.kt`:
  - com o DS3 Recomp (`com.ds3recomp.android`) instalado, o chip abre o app;
  - sem ele, um diálogo explica o que é, aponta para a página de releases e avisa que só foi testado em Adreno.
- `<queries>` no manifest para enxergar o pacote. Strings em PT/EN/ES (436/436/436).
- O Bonfire passou a ser GPL-3.0 (`8002fd4`), então dá para trazer código deles no futuro sem problema de licença.

## Pendente

- Embutir de verdade (launcher do Bonfire no lugar da launcher deles) exige reconstruir a série de patches ou o
  autor publicar a árvore final. Fica para quando houver uma árvore que compile.
- Os itens do gow3 e do tlou que valem para DS1 e DS2 estão em `reports/02` (seção "Otimizações vindas do gow3 e do
  tlou").
