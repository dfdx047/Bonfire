# 06 — DFDRecomp: recompilação x86-64

Data: 2026-12-10 · Repositório: `../DFDRecomp`, branch `dev/ds1-pc`, commit `fe981f8`.
Desenho completo: `DFDRecomp/docs/x64.md`.

## Escopo real

O plano pedia "portar toda a camada x86-64 → ARM64 usada no DS3". Três fatos mudam o tamanho disso:
- O ds3-recomp recompila **ELF x86-64 do PS4** (ABI SysV e HLE do sistema do PS4, via shadPS4). Os jogos PC x64
  (DS2 SotFS PC, DS3 PC) são **PE32+ do Windows** (ABI Win64 e HLE de kernel32/d3d). Só o decodificador e o modelo de
  registradores se aproveitam; o resto é de outra plataforma.
- O runtime do DFDRecomp é todo de 32 bits: `X86Context`, `mem_r32(base, uint32_t)` e `load_pe32_image`. O x64
  completo é um segundo codegen mais um segundo HLE.
- Por isso a etapa foi dividida. Primeiro o front end, testável e sem risco para o x32. Depois o codegen e o runtime,
  com o desenho já fechado.

## Feito (`fe981f8`)

- Leitura de PE32+:
  - máquina 0x8664, cabeçalho 0x20B;
  - imports de 8 bytes;
  - relocações DIR64.
- **Rebase em 32 bits:** a imagem é vista em 0x10000000. É a mesma ideia do runtime planejado, "x64 com endereços de
  32 bits": jogos `/DYNAMICBASE` podem ser mapeados abaixo de 4 GB, com heap e pilha também abaixo de 4 GB.
- Decodificação em modo 64 bits; `call`/`jmp [rip+X]` reconhecidos como imports.
- Switch x64 (tabela relativa do MSVC e do clang), com limite provado por `cmp` ou `and`.
- `.pdata` como semente de funções.
- `--emit` recusa PE32+ com mensagem clara.

## Validação

| Teste | Resultado |
|---|---|
| `tests/run_x64_frontend.sh`, exemplo x64 (clang + lld-link) | PE32+, 6 de 6 funções, `.pdata` lido, switch de 8 casos com limite provado, 0 erros de decodificação |
| Mesmo script, exemplo x86 | 6 funções, switch de 6 casos, `--emit` com 0 traps |
| `ctest` | 100% |
| **DS1 PC (`DARKSOULS.exe`), antes × depois** | **saída de `--emit` idêntica byte a byte** (91.941 funções, 63 arquivos, 1.397 traps) |

## Próximos passos

1. TLS e Load Config do PE32+.
2. `X86Context64`, instruções inteiras e `call`/`ret` Win64, com teste diferencial contra o Unicorn em modo 64 bits.
3. SSE2 (reuso do `codegen_fp_simd`).
4. HLE Win64 mínimo e o exemplo x64 rodando de ponta a ponta. Só depois disso um executável de jogo x64.
