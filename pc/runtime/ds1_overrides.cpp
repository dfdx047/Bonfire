// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "ds1_runtime.hpp"
#include "dfd/rt/x87_ops.hpp"

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>

// Overrides nativos C++ de funcoes quentes da CRT MSVC (sobrescrevem os aliases fracos DFD_WEAK_ALIAS)
// Alem de resolverem jump tables internas de resto (len & 3), aceleram o jogo inteiro em ~10%!
extern "C" {

void sub_009E5E40(dfd::rt::X86Context& ctx, uint8_t* base);
void __imp__sub_00645560(dfd::rt::X86Context& ctx, uint8_t* base);
void __imp__sub_006455D0(dfd::rt::X86Context& ctx, uint8_t* base);
void __imp__sub_00F91770(dfd::rt::X86Context& ctx, uint8_t* base);

// 60 FPS unlock (DSfix-style):
// 0x00645560 = CSFlipper::GetPresentIntervalDivisor (thiscall, 0 stack args)
void sub_00645560(dfd::rt::X86Context& ctx, uint8_t* base) {
    const auto& cfg = ds1::graphics_config();
    if (cfg.unlock_fps && cfg.fps_cap > 30) {
        ds1::ret_thiscall(ctx, 0, 0u);
        return;
    }
    __imp__sub_00645560(ctx, base);
}

// 0x006455D0 = CSFlipper::WaitForNextFrame (thiscall, ret 0xC = 3 stack args)
void sub_006455D0(dfd::rt::X86Context& ctx, uint8_t* base) {
    const auto& cfg = ds1::graphics_config();
    if (cfg.unlock_fps && cfg.fps_cap > 30) {
        ds1::ret_thiscall(ctx, 3, 0u);
        return;
    }
    __imp__sub_006455D0(ctx, base);
}

// 0x00F91770 = main per-frame simulation step (cdecl, 0 stack args): atualiza dt em 0x011E7E90 / 0x011E7CF0
void sub_00F91770(dfd::rt::X86Context& ctx, uint8_t* base) {
    const auto& cfg = ds1::graphics_config();
    double dt = 1.0 / 30.0;
    if (cfg.unlock_fps && cfg.fps_cap > 30) {
        using clock = std::chrono::steady_clock;
        static clock::time_point s_prev_tp{};
        static bool s_has_prev = false;
        const auto now = clock::now();
        if (!s_has_prev) {
            s_has_prev = true;
            dt = 1.0 / 60.0;
        } else {
            dt = std::chrono::duration<double>(now - s_prev_tp).count();
            dt = std::clamp(dt, 0.004, 1.0 / 15.0);
        }
        s_prev_tp = now;
    }
    const float dt_f = static_cast<float>(dt);
    const double dt_d = dt;
    std::memcpy(base + 0x011E7E90u, &dt_f, sizeof(float));
    std::memcpy(base + 0x011E7CF0u, &dt_d, sizeof(double));
    __imp__sub_00F91770(ctx, base);
}

// --- Vetores de 4 floats chamados milhares de vezes por frame (perfil Odin 3, thread principal:
// sub_004078D0 6,8% e sub_00407F50 6,0%). O custo era quase todo de chamada recompilada (carga/flush de
// contexto, prologo com alinhamento de pilha). Versoes nativas com o mesmo resultado bit a bit.

// 0x004078D0: cdecl Vec4* add(Vec4* out, const Vec4* a, const Vec4* b). O original converte cada
// componente para double, soma e arredonda para float: identico a soma direta em float (double tem
// mais que 2*24+2 bits de mantissa). Mesma ordem de leitura/escrita por componente; eax = out.
void sub_004078D0(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t out = ds1::arg(ctx, base, 0);
    const uint32_t a = ds1::arg(ctx, base, 1);
    const uint32_t b = ds1::arg(ctx, base, 2);
    float va = 0.f, vb = 0.f, r = 0.f;
    for (uint32_t i = 0; i < 4; ++i) {
        std::memcpy(&va, base + a + i * 4u, 4);
        std::memcpy(&vb, base + b + i * 4u, 4);
        r = va + vb;
        std::memcpy(base + out + i * 4u, &r, 4);
    }
    ctx.ecx = a;
    ctx.edx = b;
    ctx.xmm[0] = {}; std::memcpy(&ctx.xmm[0].u32[0], &r, 4);
    ctx.xmm[1] = {}; ctx.xmm[1].f64[0] = vb;  // original: cvtps2pd de b[3]
    ctx.eip_atual = ds1::rd32(base, ctx.esp);
    ds1::ret_cdecl(ctx, out);
}

// 0x00407F50: bool not_equal(Vec4* a /*eax*/, const Vec4* b /*[esp+4]*/), ret 4. Igualdade ordenada por
// componente (comisd apos cvtss2sd; NaN -> diferente, -0 == +0); o final e `cmp al,0x80; setnz`, entao
// retorna 1 se ALGUMA componente diferir e 0 se as 4 forem iguais.
// Registradores de saida como no original: eax = ecx = resultado, edx = mascara da componente z.
void sub_00407F50(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t a = ctx.eax;
    const uint32_t b = ds1::arg(ctx, base, 0);
    float fa[4], fb[4];
    std::memcpy(fa, base + a, 16);
    std::memcpy(fb, base + b, 16);
    const bool eq0 = fa[0] == fb[0], eq1 = fa[1] == fb[1], eq2 = fa[2] == fb[2], eq3 = fa[3] == fb[3];
    const uint32_t res = (eq0 && eq1 && eq2 && eq3) ? 0u : 1u;
    ctx.ecx = res;
    ctx.edx = eq2 ? 0xFFFFFFFFu : 0u;
    ctx.xmm[0] = {}; ctx.xmm[0].f64[0] = fb[3];
    ctx.xmm[1] = {}; ctx.xmm[1].f64[0] = fa[3];
    ctx.eip_atual = ds1::rd32(base, ctx.esp);
    ds1::ret_stdcall(ctx, 1, res);
}

// --- Checagens /RTC do MSVC (o executavel do DS1 PTDE saiu compilado com elas). Num jogo que roda certo elas
// so gastam: 0x00AC6A98 (_RTC_CheckStackVars, 1242 chamadas no codigo) era a funcao mais quente do perfil no
// Mi A3 (3%), e 0x00AC6A75 (_RTC_CheckEsp) e a funcao mais chamada do codigo gerado (10889 pontos), onde o
// recompilador ja tinha descartado a comparacao que a alimenta. Os chamadores salvam e restauram eax/edx e
// recarregam ecx; o retorno vazio preserva todos os registradores. DS1_PC_KEEP_RTC=1 chama os originais.
void __imp__sub_00AC6A98(dfd::rt::X86Context& ctx, uint8_t* base);
void __imp__sub_00AC6A75(dfd::rt::X86Context& ctx, uint8_t* base);

static bool ds1_keep_rtc() {
    static const bool keep = [] {
        const char* v = std::getenv("DS1_PC_KEEP_RTC");
        return v && v[0] == '1';
    }();
    return keep;
}

// 0x00AC6A98: __fastcall _RTC_CheckStackVars(void* frame /*ecx*/, _RTC_framedesc* desc /*edx*/)
void sub_00AC6A98(dfd::rt::X86Context& ctx, uint8_t* base) {
    if (ds1_keep_rtc()) { __imp__sub_00AC6A98(ctx, base); return; }
    ctx.eip_atual = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
}

// 0x00AC6A75: _RTC_CheckEsp (jnz falha; ret)
void sub_00AC6A75(dfd::rt::X86Context& ctx, uint8_t* base) {
    if (ds1_keep_rtc()) { __imp__sub_00AC6A75(ctx, base); return; }
    ctx.eip_atual = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
}

// CRT MSVC memmove @ 0x00ABDF10: cdecl void* memmove(void* dst, const void* src, size_t n)
void sub_00ABDF10(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t dst = ds1::arg(ctx, base, 0);
    const uint32_t src = ds1::arg(ctx, base, 1);
    const uint32_t len = ds1::arg(ctx, base, 2);
    if (len && dst != src) {
        std::memmove(base + dst, base + src, len);
    }
    ds1::ret_cdecl(ctx, dst);
}

// CRT MSVC memcpy @ 0x00AC0B20: cdecl void* memcpy(void* dst, const void* src, size_t n)
void sub_00AC0B20(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t dst = ds1::arg(ctx, base, 0);
    const uint32_t src = ds1::arg(ctx, base, 1);
    const uint32_t len = ds1::arg(ctx, base, 2);
    if (len && dst != src) {
        std::memmove(base + dst, base + src, len);
    }
    ds1::ret_cdecl(ctx, dst);
}

// Construtor 0x004AB1A0: thiscall(ecx=this) -> zera 0x7C bytes e retorna this
void ds1_ctor_004AB1A0(dfd::rt::X86Context& ctx, uint8_t* base) {
    if (ctx.ecx) {
        std::memset(base + ctx.ecx, 0, 0x7Cu);
    }
    ctx.eax = ctx.ecx;
    ctx.esp += 4u;
}

// Vtable state setters @ 0x00E64610 / 0x00E64620 / 0x00E64640 (thiscall ret 4)
void ds1_fn_00E64610(dfd::rt::X86Context& ctx, uint8_t* base) {
    ds1::wr32(base, ctx.ecx + 0x14u, 6u);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 8u;
    ctx.eip_atual = ret_va;
}
void ds1_fn_00E64620(dfd::rt::X86Context& ctx, uint8_t* base) {
    uint32_t v = (base[ctx.ecx + 0x1Cu] != 0) ? 5u : 4u;
    ds1::wr32(base, ctx.ecx + 0x14u, v);
    ctx.eax = v;
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 8u;
    ctx.eip_atual = ret_va;
}
void ds1_fn_00E64640(dfd::rt::X86Context& ctx, uint8_t* base) {
    if (base[ctx.ecx + 0x1Cu] != 0) {
        uint32_t a = ds1::rd32(base, ctx.ecx + 0x20u);
        ctx.eax = a;
        if (base[a + 0x72u] != 0) {
            ds1::wr32(base, ctx.ecx + 0x14u, 3u);
        }
    } else {
        ds1::wr32(base, ctx.ecx + 0x14u, 4u);
    }
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 8u;
    ctx.eip_atual = ret_va;
}

// MSVC CRT atan2 x87 dispatch table targets (called via tail-jmp from 0x00ACF971)
void ds1_crt_atan2_00AD4A8C(dfd::rt::X86Context& ctx, uint8_t* base) {
    static constexpr double kPi = 3.14159265358979323846;
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double x = std::fabs(dfd::rt::x87_pop(ctx.x87));
    double y = std::fabs(dfd::rt::x87_pop(ctx.x87));
    double r = std::atan2(y, x);
    if (ctx.ecx & 0xFFu) r = kPi - r;
    if ((ctx.ecx >> 8) & 0xFFu) r = -r;
    dfd::rt::x87_push(ctx.x87, r);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_atan2_00AD4AE5(dfd::rt::X86Context& ctx, uint8_t* base) {
    static constexpr double kPi = 3.14159265358979323846;
    (void)dfd::rt::x87_pop(ctx.x87);
    (void)dfd::rt::x87_pop(ctx.x87);
    double r = (ctx.ecx & 0xFFu) ? kPi : 0.0;
    if ((ctx.ecx >> 8) & 0xFFu) r = -r;
    dfd::rt::x87_push(ctx.x87, r);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_atan2_00AD4ADC(dfd::rt::X86Context& ctx, uint8_t* base) {
    static constexpr double kHalfPi = 1.57079632679489661923;
    (void)dfd::rt::x87_pop(ctx.x87);
    const double r = (ctx.ecx & 0xFFu) ? -kHalfPi : kHalfPi;
    dfd::rt::x87_push(ctx.x87, r);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_atan2_00AD4B08(dfd::rt::X86Context& ctx, uint8_t* base) {
    static constexpr double kHalfPi = 1.57079632679489661923;
    (void)dfd::rt::x87_pop(ctx.x87);
    (void)dfd::rt::x87_pop(ctx.x87);
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    const double r = ((ctx.ecx >> 8) & 0xFFu) ? -kHalfPi : kHalfPi;
    dfd::rt::x87_push(ctx.x87, r);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_exp_00ACF681(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::exp(x));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_pow_00ACF670(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double y = dfd::rt::x87_pop(ctx.x87);
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::pow(x, y));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_log_00ACF6FA(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::log(x));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_sinh_00AD4DA0(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::sinh(x));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_cosh_00AD4DF2(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::cosh(x));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_tanh_00AD4DB9(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0xFEu;
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::tanh(x));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_pop1_ret_00ACF97A(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_ret_00ACF97C(dfd::rt::X86Context& ctx, uint8_t* base) {
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_zero2_00ACF984(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    (void)dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, 0.0);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_zero1_00ACF986(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, 0.0);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_one2_00ACF98B(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    (void)dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, 1.0);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_ret1_00ACF98D(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, 1.0);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_nan_00ACF992(dfd::rt::X86Context& ctx, uint8_t* base) {
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0x07u;
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_nan2_00ACF9BD(dfd::rt::X86Context& ctx, uint8_t* base) {
    double a = dfd::rt::x87_pop(ctx.x87);
    double b = dfd::rt::x87_pop(ctx.x87);
    base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0x07u;
    dfd::rt::x87_push(ctx.x87, a + b);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_qnan2_00ACFA26(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    (void)dfd::rt::x87_pop(ctx.x87);
    if (static_cast<int8_t>(base[static_cast<uint32_t>(ctx.ebp - 0x90u)]) <= 0) {
        base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0x01u;
    }
    dfd::rt::x87_push(ctx.x87, static_cast<double>(NAN));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_qnan1_00ACFA28(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    if (static_cast<int8_t>(base[static_cast<uint32_t>(ctx.ebp - 0x90u)]) <= 0) {
        base[static_cast<uint32_t>(ctx.ebp - 0x90u)] = 0x01u;
    }
    dfd::rt::x87_push(ctx.x87, static_cast<double>(NAN));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_expinf_00ACF7C1(dfd::rt::X86Context& ctx, uint8_t* base) {
    (void)dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, (ctx.ecx & 0xFFu) ? 0.0 : INFINITY);
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}
void ds1_crt_fmod_00AC1534(dfd::rt::X86Context& ctx, uint8_t* base) {
    double y = dfd::rt::x87_pop(ctx.x87);
    double x = dfd::rt::x87_pop(ctx.x87);
    dfd::rt::x87_push(ctx.x87, std::fmod(x, y));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}

// MSVC CRT _cfltcvt_tab float formatting/parsing helpers (called via DecodePointer in _output_l / _input_l)
static void crt_cropzeros_impl(char* buf) {
    if (!buf) return;
    char* p = buf;
    while (*p && *p != '.') ++p;
    if (*p != '.') return;
    ++p;
    while (*p && *p != 'e' && *p != 'E') ++p;
    char* stop = p;
    --p;
    while (*p == '0') --p;
    if (*p != '.') ++p;
    while ((*p++ = *stop++) != '\0') {}
}

void ds1_crt_cropzeros_00ACE016(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t buf_va = ds1::arg(ctx, base, 0);
    if (buf_va) crt_cropzeros_impl(reinterpret_cast<char*>(base + buf_va));
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}

void ds1_crt_forcdecpt_00ACDFA3(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t buf_va = ds1::arg(ctx, base, 0);
    if (buf_va) {
        char* p = reinterpret_cast<char*>(base + buf_va);
        bool hold = (std::tolower(static_cast<unsigned char>(*p)) != 'e');
        while (hold) {
            ++p;
            hold = (std::isdigit(static_cast<unsigned char>(*p)) != 0);
        }
        if (std::tolower(static_cast<unsigned char>(*p)) == 'x') {
            p += 2;
        }
        char holdchar = *p;
        *p++ = '.';
        do {
            char next = *p;
            *p = holdchar;
            holdchar = next;
        } while (*p++ != '\0');
    }
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}

void ds1_crt_positive_00ACE098(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t arg_va = ds1::arg(ctx, base, 0);
    double val = 0.0;
    if (arg_va) std::memcpy(&val, base + arg_va, sizeof(double));
    ds1::ret_cdecl(ctx, (val >= 0.0) ? 1u : 0u);
}

void ds1_crt_fassign_00ACE0B4(dfd::rt::X86Context& ctx, uint8_t* base) {
    const uint32_t flag = ds1::arg(ctx, base, 0);
    const uint32_t dst_va = ds1::arg(ctx, base, 1);
    const uint32_t str_va = ds1::arg(ctx, base, 2);
    if (dst_va && str_va) {
        const char* s = reinterpret_cast<const char*>(base + str_va);
        if (flag) {
            double v = std::strtod(s, nullptr);
            std::memcpy(base + dst_va, &v, sizeof(double));
        } else {
            float v = std::strtof(s, nullptr);
            std::memcpy(base + dst_va, &v, sizeof(float));
        }
    }
    uint32_t ret_va = ds1::rd32(base, ctx.esp);
    ctx.esp += 4u;
    ctx.eip_atual = ret_va;
}

} // extern "C"

namespace ds1 {
void register_ds1_extra_functions() {
    auto& rt = dfd::rt::Runtime::instance();
    rt.register_function(0x00645560u, &sub_00645560);
    rt.register_function(0x006455D0u, &sub_006455D0);
    rt.register_function(0x00F91770u, &sub_00F91770);
    rt.register_function(0x004AB1A0u, &ds1_ctor_004AB1A0);
    rt.register_function(0x009E5E00u, &sub_009E5E40);
    rt.register_function(0x00E64610u, &ds1_fn_00E64610);
    rt.register_function(0x00E64620u, &ds1_fn_00E64620);
    rt.register_function(0x00E64640u, &ds1_fn_00E64640);
    rt.register_function(0x00AD4A8Cu, &ds1_crt_atan2_00AD4A8C);
    rt.register_function(0x00AD4AE5u, &ds1_crt_atan2_00AD4AE5);
    rt.register_function(0x00AD4ADCu, &ds1_crt_atan2_00AD4ADC);
    rt.register_function(0x00AD4B08u, &ds1_crt_atan2_00AD4B08);
    rt.register_function(0x00ACF681u, &ds1_crt_exp_00ACF681);
    rt.register_function(0x00ACF670u, &ds1_crt_pow_00ACF670);
    rt.register_function(0x00ACF6FAu, &ds1_crt_log_00ACF6FA);
    rt.register_function(0x00AD4DA0u, &ds1_crt_sinh_00AD4DA0);
    rt.register_function(0x00AD4DF2u, &ds1_crt_cosh_00AD4DF2);
    rt.register_function(0x00AD4DB9u, &ds1_crt_tanh_00AD4DB9);
    rt.register_function(0x00ACF97Au, &ds1_crt_pop1_ret_00ACF97A);
    rt.register_function(0x00ACF97Cu, &ds1_crt_ret_00ACF97C);
    rt.register_function(0x00ACF984u, &ds1_crt_zero2_00ACF984);
    rt.register_function(0x00ACF986u, &ds1_crt_zero1_00ACF986);
    rt.register_function(0x00ACF98Bu, &ds1_crt_one2_00ACF98B);
    rt.register_function(0x00ACF98Du, &ds1_crt_ret1_00ACF98D);
    rt.register_function(0x00ACF992u, &ds1_crt_nan_00ACF992);
    rt.register_function(0x00ACF9BDu, &ds1_crt_nan2_00ACF9BD);
    rt.register_function(0x00ACF9BFu, &ds1_crt_nan2_00ACF9BD);
    rt.register_function(0x00ACF9E7u, &ds1_crt_nan2_00ACF9BD);
    rt.register_function(0x00ACFA26u, &ds1_crt_qnan2_00ACFA26);
    rt.register_function(0x00AD4B01u, &ds1_crt_qnan2_00ACFA26);
    rt.register_function(0x00ACFA28u, &ds1_crt_qnan1_00ACFA28);
    rt.register_function(0x00ACF7C1u, &ds1_crt_expinf_00ACF7C1);
    rt.register_function(0x00AC1534u, &ds1_crt_fmod_00AC1534);
    rt.register_function(0x00ACE016u, &ds1_crt_cropzeros_00ACE016);
    rt.register_function(0x00ACE142u, &ds1_crt_cropzeros_00ACE016);
    rt.register_function(0x00ACDFA3u, &ds1_crt_forcdecpt_00ACDFA3);
    rt.register_function(0x00ACE12Fu, &ds1_crt_forcdecpt_00ACDFA3);
    rt.register_function(0x00ACE098u, &ds1_crt_positive_00ACE098);
    rt.register_function(0x00ACE0B4u, &ds1_crt_fassign_00ACE0B4);
    rt.register_function(0x00ACE0F6u, &ds1_crt_fassign_00ACE0B4);
}
} // namespace ds1
