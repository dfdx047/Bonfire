# DS3 no Mali — camada `VkLayer_bonfire_mali`

**Data:** 2026-12-11. **Branch:** `dev/bonfire-0.5`.
**Aparelho de trabalho:** Poco X6 Pro (Mali-G615, driver Arm r44p1).
**Código:** `tools/ds3/mali_layer/`. **Logs e capturas:** `build/lab/ds3/mali/run/` (`mali*.log`, `ab1_*.log`,
`shots/`).

## 1. Resultado

| Etapa | Antes | Agora |
|---|---|---|
| Criação do device | Aborta (faltam push descriptor, nullDescriptor, vertex attribute divisor) | Sobe |
| Texturas | Aborta (o driver Arm não tem BC) | BC1–7 descomprimidas em compute |
| Tela título | Toda preta a 30 FPS | Correta a 30 FPS (`shots/run4_title.png`) |
| Menus, brilho, filme de abertura | — | Corretos, com as exceções da seção 4 |
| Criação de personagem | `VK_ERROR_DEVICE_LOST` | Correta, 14–16 FPS |
| Mundo (Cemitério das Cinzas) | — | **Imagem correta, 11–12 FPS** (`shots/world.png`, `w*.png`) |

**Meta não atingida:** 30 FPS estáveis no mundo.

## 2. O que a camada faz

Ela só age no driver Arm (`driverID 9`). Em qualquer outro driver, nada muda. Carrega como camada Android ou como
`BB_VULKAN_DRIVER`, em modo proxy sobre o `libvulkan.so`, que é o que o bb-probe usa.

| Função | Como | Commit |
|---|---|---|
| `VK_KHR_push_descriptor` | Vira um set alocado de um pool por command buffer | `0bd95c5` |
| `VK_EXT_robustness2` (nullDescriptor) | Handles nulos viram recursos falsos; o tipo de view vem da reflexão do SPIR-V | `0bd95c5` |
| `VK_EXT_vertex_attribute_divisor` | Anunciada; divisor ≠ 1 é registrado no log | `0bd95c5` |
| Texturas BC | Imagens BC viram RGBA8/R8/RG8/RGBA16F. Cada `vkCmdCopyBufferToImage` é decodificado em compute com os shaders do Granite (MIT, `shaders/LICENSE.granite`), e o estado de compute do app é restaurado. | `0dd1f2a`, `7b0bf7d` |
| Bug do driver r44p1 no bloco de I/O | Um tipo Block usado na entrada e na saída do TES não desenha nada. A camada cria um tipo gêmeo para a saída, como o glslang faz. Isso resolveu a tela preta. | `7b0bf7d` |
| `gl_ClipDistance` sem `shaderClipDistance` | A saída vira variável Private. Resolveu o `DEVICE_LOST` no primeiro pass de sombra da criação de personagem. | `537fd45` |

**Testes no aparelho** (`tools/ds3/mali_layer/test`, `874a8bb`):
- `devtest`: push descriptor, nullDescriptor e BC1/BC4;
- `recttest`: desenha um retângulo com os shaders capturados do jogo. Sem a correção pinta 0 de 4096 pixels; com
  ela, 4096 de 4096.

O SPIR-V reescrito passa no `spirv-val`.

### Chaves de ambiente (todas desligadas por padrão, exceto as correções)

| Chave | Efeito |
|---|---|
| `BONFIRE_MALI_LAYER=0` | Desliga a camada |
| `BONFIRE_MALI_IOFIX=0` / `BONFIRE_MALI_CLIPFIX=0` | Desligam as correções de SPIR-V |
| `BONFIRE_MALI_BC_DECODE=0` | Descarta as cargas BC (teste A/B) |
| `BONFIRE_MALI_ROBUST=0/1` | Desliga ou força o robustBufferAccess. Com 0, o device se perde. |
| `BONFIRE_MALI_MAX_ANISO=<n>` | Limita a anisotropia |
| `BONFIRE_MALI_MARKS=1/2` | Marcas de GPU por pass ou por draw; no `DEVICE_LOST`, mostra onde a GPU parou |
| `BONFIRE_MALI_GPUTIME=1` | Tempo de GPU por pass, dispatch e cópia, 2 s a cada 12 (`026685b`) |
| `BONFIRE_MALI_TRACE`, `_DUMP_DIR/_TRIGGER/_PASSES`, `_SPV_DIR`, `_VALIDATION` | Trace, dump dos alvos dos passes (`dump2png.py`), SPIR-V de cada módulo, validation layer encadeada |

## 3. Onde vai o tempo no mundo (Poco)

- **12 FPS**, ~83 ms por quadro, ~775 draws por quadro.
- A thread de GPU do renderer passa ~72% do tempo esperando a GPU ("GPU ticks"). **O limite é a GPU, não a CPU.**
- O G-buffer 640x360 (5 cores + D32S8, 1 amostra) era cortado ~27 vezes por quadro por cópias de buffer entre os
  draws. Com `BB_HOIST_HOLD_SIGNALS=1`, as cópias sobem para antes do pass e os passes reabertos caem de 42 para 13
  por quadro. O ganho foi pequeno: de **11,2 para 12 FPS**.
- Anisotropia 1 não muda o FPS.
- O custo está espalhado pelo quadro todo. Isso levantou a suspeita de throttling: **o thermalservice registrou
  90 °C em estado crítico** (`mStatus=4`) durante os testes. O Poco não dá acesso ao clock da GPU (`ged`/`gpufreq`
  negados), então não dá para confirmar o throttling diretamente.

## 4. Defeitos que continuam

- **Glifos faltando** em palavras de menu ("Load Game", "Log In"). O bug é separado do BC e do bloco de I/O.
- **Barra de brilho** com um bloco escuro.
- **Planos de recorte do usuário descartados** pelo contorno do `gl_ClipDistance`. Até agora não houve erro visível.
- **Acessos fora do limite** reais no renderer: o `robustBufferAccess` precisa ficar ligado.
- **`VK_EXT_vertex_attribute_divisor`:** só anunciada. Se algum draw usar divisor diferente de 1, vai sair errado.

## 5. Próximos passos para chegar a 30 FPS

1. **Medir em frio.** Esperar o Poco abaixo de ~40 °C e fazer uma janela curta de 60 s com `BONFIRE_MALI_GPUTIME=1`.
   Comparar com uma janela depois de 10 min de jogo.
2. **Ordenar os passes pelo tempo de GPU** e atacar os maiores. Os candidatos já conhecidos são:
   - G-buffer;
   - luzes em tiles (cs `57719986`);
   - sombras 1024x1024;
   - passes a 1080p (cópia de UI, upscaler).
3. **Ajustes do perfil Mali:**
   - cena menor ou upscaler mais barato;
   - menos cascatas ou resolução de sombra menor;
   - `DS3_CLUSTER_CULL` em A/B (no RG Cube o plano é 0);
   - motion blur e DoF desligados (já é o padrão).
4. **Tile buffer do Mali:** ver se o G-buffer cabe no tile (5 cores + depth a 640x360). Formatos menores ou o
   `discard` dos anexos que não são lidos depois (`storeOp DONT_CARE`) podem cortar banda.
5. **Levar a camada ao RG Cube (Mali-G57)** quando o Poco estiver estável:
   - usar o AOT `aot-pgo` e `DS3_CLUSTER_CULL=0`, com o dump no cartão SD;
   - o driver Arm é o mesmo, mas a GPU é bem mais fraca: 30 FPS lá é improvável sem uma cena bem menor.
6. **Bonfire:** recompilar a camada (`tools/ds3/mali_layer/build.sh` → `build/lab/ds3/mali/layer/`) antes do APK, e
   testar o INICIAR do DS3 no Poco pelo Bonfire. Até agora o Poco só rodou pelo app DS3 Recomp com
   `tools/ds3/mali_layer/poco_setup.sh`.

## 6. Como reproduzir

```sh
tools/ds3/mali_layer/build.sh                 # camada + shaders BC + testes (NDK r29)
tools/ds3/mali_layer/poco_setup.sh layer      # copia a camada e escreve o bionic-local.sh (run-as + cat >)
tools/ds3/mali_layer/poco_setup.sh run        # abre o DS3 Recomp
build/lab/ds3/mali/run/to_world.sh            # título → Continue → mundo (pad pelo android-pad.state)
tools/ds3/mali_layer/poco_setup.sh log <tag>  # copia o android-game.log para build/lab/ds3/mali/run/<tag>.log
tools/ds3/mali_layer/poco_setup.sh undo       # tira a camada (o app e o dump ficam)
```

**Regras do Poco:**
- nada de `sed -i` nem `adb push` sobre arquivos do app;
- fazer backup do save do DS2 antes de testes no Bonfire;
- fechar o jogo logo depois de cada medição, para o aparelho não esquentar.
