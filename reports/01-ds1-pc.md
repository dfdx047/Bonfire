# 01 — DS1 PC (DFDRecomp + DXVK)

Data: 2026-12-09 · Branch `dev/bonfire-0.5`

## Feito

| Item | Commit |
|---|---|
| Build reproduzível (`-Pds.buildDs1Pc=true`, DXVK vendorizado com PIN, sem caminhos absolutos) | `1874bfd` |
| INI preservado e mesclado, temp path, logs de debug opcionais, vsync | `457e8de`, `acb6214` |
| Launcher: `exported=false` no release, Jogar só com a lib, teclado (IME), i18n PT/EN/ES | `acb6214` |
| Crash do `VK_EXT_full_screen_exclusive` (Adreno 830) | `5d501c8` |
| Linha `[DS1-PERF]` por segundo + extra de ambiente `ENV` em debug para testes A/B | `266d5a4` |
| Aviso em vez de SIGABRT sem Vulkan 1.3; aviso de Turnip no Snapdragon | `b87edef`, `aeaadd4` |
| Overrides nativos Vec4 add/!= + MultiByteToWideChar sem alocação | `ad6a528` |
| Só a interface JNI exportada (−11,7 MB) | `eb568f6` |
| DXVK padrão volta a ser o dxvk-native 1.9.2b (Vulkan 1.1); 2.7.1 fica opcional com `-Pds.dxvk=2` | `5cede4c` |

## FPS (Undead Asylum, save do aparelho)

| Aparelho / driver | DXVK 2.7.1 | **DXVK 1.9.2b (padrão)** |
|---|---|---|
| RG Cube, Mali-G57 (sem maintenance5) | crash em `createBuiltInComputePipeline` | **40–42 FPS**, cpu(work) ~13 ms, imagem limpa |
| Mi A3, Adreno 610 + Turnip R3 | 10,3 FPS, 47–56 ms | **12,8–13,0 FPS**, 46–53 ms, imagem limpa (antes: 12,4–13,2) |
| RP5, Adreno 650 + Turnip R2 | 51,3 FPS, 17,3 ms (48,6 antes dos overrides) | 48 FPS, 17,9 ms, imagem limpa |
| Odin 3, Adreno 830 + Qualcomm 0.891 | 60 FPS, imagem corrompida | 60 FPS, imagem corrompida (pior) |
| Odin 3 + Turnip T30 | 60 FPS, imagem limpa | — |
| RP5 com driver do sistema (Vulkan 1.1) | aviso "precisa de Vulkan 1.3" | aceito pela checagem (não testado no mundo) |

O DXVK 2.7.1 só vale a pena no Adreno com Turnip (+6% no RP5). Um próximo passo possível é empacotar os dois e
escolher em tempo de execução, por `maintenance5`.

## Pendente

- Validação no Mi A3 e no RG Cube (alvos do plano).
- Próximos pontos quentes no RP5 (perfil plano, cada um com 2–3,6%): `sub_00AC6A98`, `sub_00553700`/`005537E0`, `sub_00593E40`, `sub_004144D0`, `sub_00421DE0`.
- Gatear os logs `[DFD-*]` sempre ligados do runtime DFDRecomp.
- Tela preta em 1 de 5 boots ao relançar em menos de 1 s (processo `:game` anterior ainda vivo).
