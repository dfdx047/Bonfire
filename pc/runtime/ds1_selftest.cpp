// Autoteste do setjmp/longjmp (P2) com as funcoes reais da Lua do jogo. Roda com DS1_PC_SELFTEST=1, antes do jogo.
//
//   luaD_rawrunprotected 0x006980B0 (L, funcao, ud) -> status    luaD_throw 0x00698070 (L, status)
#include "ds1_runtime.hpp"

#include <cstdio>

extern "C" {
void sub_006980B0(dfd::rt::X86Context& ctx, uint8_t* base);
void sub_00698070(dfd::rt::X86Context& ctx, uint8_t* base);
}

namespace ds1 {

namespace {

// Enderecos sem funcao (enchimento depois do luaD_throw), usados so durante o teste.
constexpr uint32_t kOk = 0x006980A5u, kThrows = 0x006980A7u, kNested = 0x006980A9u;
constexpr uint32_t kErrorJmp = 0x58u;
uint32_t g_inner_status = 0;

void push(X86Context& ctx, uint8_t* base, uint32_t v) { ctx.esp -= 4; wr32(base, ctx.esp, v); }
void ret(X86Context& ctx) { ctx.esp += 4; }

uint32_t rawrun(X86Context& ctx, uint8_t* base, uint32_t L, uint32_t fn) {
    push(ctx, base, 0); push(ctx, base, fn); push(ctx, base, L); push(ctx, base, 0xDEAD0001u);
    sub_006980B0(ctx, base);
    ctx.esp += 12;
    return ctx.eax;
}
void raise(X86Context& ctx, uint8_t* base, uint32_t L, uint32_t status) {
    ctx.ebx = 0x11111111; ctx.esi = 0x22222222; ctx.edi = 0x33333333;
    ctx.esp -= 0x140;  // sujeira na pilha, como em funcoes aninhadas
    push(ctx, base, status); push(ctx, base, L); push(ctx, base, 0xDEAD0001u);
    sub_00698070(ctx, base);
    std::fprintf(stderr, "[DS1-TESTE] luaD_throw voltou: o longjmp nao funcionou\n");
}
void ok(X86Context& ctx, uint8_t*) { ctx.eax = 1234; ret(ctx); }
void throws(X86Context& ctx, uint8_t* base) { raise(ctx, base, rd32(base, ctx.esp + 4), 2); ret(ctx); }
void nested(X86Context& ctx, uint8_t* base) {
    const uint32_t L = rd32(base, ctx.esp + 4);
    g_inner_status = rawrun(ctx, base, L, kThrows);
    raise(ctx, base, L, 4);
    ret(ctx);
}

} // namespace

bool longjmp_selftest(X86Context& ctx, uint8_t* base) {
    auto& rt = dfd::rt::Runtime::instance();
    const uint32_t L = dfd::rt::KernelState::instance().process_heap().alloc(0x100, true);
    rt.register_function(kOk, ok);
    rt.register_function(kThrows, throws);
    rt.register_function(kNested, nested);
    const X86Context before = ctx;
    bool pass = L != 0;
    const auto check = [&](const char* what, uint32_t fn, uint32_t want) {
        ctx.ebx = 0xAAAA0001; ctx.esi = 0xAAAA0002; ctx.edi = 0xAAAA0003; ctx.ebp = before.ebp;
        const uint32_t esp = ctx.esp, status = rawrun(ctx, base, L, fn);
        const bool good = status == want && ctx.esp == esp && ctx.ebp == before.ebp && ctx.ebx == 0xAAAA0001 &&
                          ctx.esi == 0xAAAA0002 && ctx.edi == 0xAAAA0003 && rd32(base, L + kErrorJmp) == 0;
        std::fprintf(stderr, "[DS1-TESTE] %s: %s (status %u)\n", what, good ? "ok" : "FALHOU", status);
        pass = pass && good;
    };
    check("sem erro", kOk, 0);
    check("erro", kThrows, 2);
    check("erro dentro de erro", kNested, 4);
    pass = pass && g_inner_status == 2;
    for (int i = 0; i < 20000 && pass; ++i) pass = rawrun(ctx, base, L, kThrows) == 2 && ctx.esp == before.esp;
    ctx = before;
    std::fprintf(stderr, "[DS1-TESTE] setjmp/longjmp: %s\n", pass ? "PASSOU" : "FALHOU");
    return pass;
}

} // namespace ds1
