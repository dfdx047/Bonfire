# 01 — DS1 PC (DFDRecomp + DXVK 2.7.1)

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

## FPS (Undead Asylum, save "cn", mesma câmera)

| Aparelho / driver | Antes | Depois |
|---|---|---|
| Odin 3, Adreno 830, Qualcomm 0.891 | crash na swapchain | 60 FPS (limite), cpu(work) 12,5 → ~11,5 ms, mas imagem corrompida (driver) |
| Odin 3, Turnip T30 | — | 60 FPS, imagem limpa |
| RP5, Adreno 650, driver do sistema (Vulkan 1.1) | SIGABRT sem mensagem | aviso "precisa de Vulkan 1.3" |
| RP5, Turnip 27 R2 | 48,6–49,3 FPS, 20,5 ms | **51,3–51,4 FPS, 17,3 ms** |
| Mi A3, RG Cube | — | não testados (offline) |

## Pendente

- Validação no Mi A3 e no RG Cube (alvos do plano).
- Próximos pontos quentes no RP5 (perfil plano, cada um com 2–3,6%): `sub_00AC6A98`, `sub_00553700`/`005537E0`, `sub_00593E40`, `sub_004144D0`, `sub_00421DE0`.
- Gatear os logs `[DFD-*]` sempre ligados do runtime DFDRecomp.
- Tela preta em 1 de 5 boots ao relançar em menos de 1 s (processo `:game` anterior ainda vivo).
