// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "ds1_runtime.hpp"
#include "ds1_save_guard.hpp"
#include "ds1_time_util.hpp"

#include <algorithm>
#include <atomic>
#include <cctype>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <sstream>
#include <unordered_map>
#include <vector>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace ds1 {

bool g_ds1_debug = false;

namespace {

std::string g_game_root_dir = ".";
Ds1GraphicsConfig g_gfx_cfg{};

// Pool de thunks COM sinteticos em 0x7E000000 + id*4
struct ComThunkEntry {
    ComHandlerFn handler = nullptr;
    uint32_t method_id = 0;
};
std::mutex g_com_mtx;
std::vector<ComThunkEntry> g_com_thunks;

// FindFirstFileW / FindNextFileW handles
struct FindHandle {
    std::vector<fs::directory_entry> entries;
    size_t idx = 0;
};
std::mutex g_find_mtx;
std::unordered_map<uint32_t, FindHandle> g_find_handles;
std::atomic<uint32_t> g_next_find_handle{0x50000001u};

// Memoria guest para strings de ambiente / command line / modulename
uint32_t g_cmdline_a_va = 0;
uint32_t g_cmdline_w_va = 0;
uint32_t g_env_a_va = 0;
uint32_t g_env_w_va = 0;
uint32_t g_hwnd_main = 0x00010001u;

struct QueuedWinMsg {
    uint32_t msg;
    uint32_t wparam;
    uint32_t lparam;
};
std::mutex g_msg_mtx;
std::vector<QueuedWinMsg> g_msg_queue;
std::atomic<uint64_t> g_vk_down_until_ms[256]{};

static uint64_t now_ms_monotonic() {
    using namespace std::chrono;
    return static_cast<uint64_t>(duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count());
}

uint32_t alloc_guest_buf(size_t size) {
    return dfd::rt::KernelState::instance().process_heap().alloc(static_cast<uint32_t>(size), false);
}

void ensure_process_strings(uint8_t* base) {
    if (g_cmdline_a_va) return;
    const std::string cmd = "C:\\DARKSOULS.exe";
    g_cmdline_a_va = alloc_guest_buf(256);
    write_cstr(base, g_cmdline_a_va, 256, cmd);
    g_cmdline_w_va = alloc_guest_buf(512);
    write_wstr(base, g_cmdline_w_va, 256, cmd);

    g_env_a_va = alloc_guest_buf(64);
    std::memset(base + g_env_a_va, 0, 64);
    std::memcpy(base + g_env_a_va, "PATH=C:\\\0\0", 10);

    g_env_w_va = alloc_guest_buf(128);
    std::memset(base + g_env_w_va, 0, 128);
    write_wstr(base, g_env_w_va, 32, "PATH=C:\\");
}

// ============================================================================
// KERNEL32 HLE (110 imports extras alem do DFDRecomp base)
// ============================================================================

void k32_GetCommandLineA(X86Context& ctx, uint8_t* base) { ensure_process_strings(base); ret_stdcall(ctx, 0, g_cmdline_a_va); }
void k32_GetCommandLineW(X86Context& ctx, uint8_t* base) { ensure_process_strings(base); ret_stdcall(ctx, 0, g_cmdline_w_va); }
void k32_GetEnvironmentStrings(X86Context& ctx, uint8_t* base) { ensure_process_strings(base); ret_stdcall(ctx, 0, g_env_a_va); }
void k32_GetEnvironmentStringsW(X86Context& ctx, uint8_t* base) { ensure_process_strings(base); ret_stdcall(ctx, 0, g_env_w_va); }
void k32_FreeEnvironmentStringsA(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 1, 1); }
void k32_FreeEnvironmentStringsW(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 1, 1); }
void k32_SetEnvironmentVariableA(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 2, 1); }

void k32_GetStartupInfoA(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    if (p) {
        std::memset(base + p, 0, 68);
        wr32(base, p, 68);
    }
    ret_stdcall(ctx, 1, 0);
}

void k32_GetModuleHandleA(X86Context& ctx, uint8_t* base) {
    uint32_t name_va = arg(ctx, base, 0);
    if (name_va == 0) { ret_stdcall(ctx, 1, 0x00400000u); return; }
    std::string n = read_cstr(base, name_va);
    std::transform(n.begin(), n.end(), n.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (n.find("darksouls") != std::string::npos) { ret_stdcall(ctx, 1, 0x00400000u); return; }
    if (n.find("kernel32") != std::string::npos)  { ret_stdcall(ctx, 1, 0x76000000u); return; }
    if (n.find("ntdll") != std::string::npos)     { ret_stdcall(ctx, 1, 0x77000000u); return; }
    if (n.find("user32") != std::string::npos)    { ret_stdcall(ctx, 1, 0x75000000u); return; }
    if (n.find("d3d9") != std::string::npos)      { ret_stdcall(ctx, 1, 0x74000000u); return; }
    ret_stdcall(ctx, 1, 0);
}

void k32_GetModuleHandleW(X86Context& ctx, uint8_t* base) {
    uint32_t name_va = arg(ctx, base, 0);
    if (name_va == 0) { ret_stdcall(ctx, 1, 0x00400000u); return; }
    std::string n = read_wstr(base, name_va);
    std::transform(n.begin(), n.end(), n.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (n.find("darksouls") != std::string::npos) { ret_stdcall(ctx, 1, 0x00400000u); return; }
    if (n.find("kernel32") != std::string::npos)  { ret_stdcall(ctx, 1, 0x76000000u); return; }
    if (n.find("ntdll") != std::string::npos)     { ret_stdcall(ctx, 1, 0x77000000u); return; }
    if (n.find("user32") != std::string::npos)    { ret_stdcall(ctx, 1, 0x75000000u); return; }
    ret_stdcall(ctx, 1, 0);
}

void k32_GetModuleFileNameA(X86Context& ctx, uint8_t* base) {
    uint32_t buf = arg(ctx, base, 1);
    uint32_t cap = arg(ctx, base, 2);
    std::string p = "C:\\DARKSOULS.exe";
    uint32_t len = write_cstr(base, buf, cap, p);
    ret_stdcall(ctx, 3, len);
}

void k32_GetModuleFileNameW(X86Context& ctx, uint8_t* base) {
    uint32_t buf = arg(ctx, base, 1);
    uint32_t cap = arg(ctx, base, 2);
    std::string p = "C:\\DARKSOULS.exe";
    uint32_t len = write_wstr(base, buf, cap, p);
    ret_stdcall(ctx, 3, len);
}

void k32_LoadLibraryA(X86Context& ctx, uint8_t* base) {
    std::string n = read_cstr(base, arg(ctx, base, 0));
    DS1_DLOG("[DS1-K32] LoadLibraryA(\"%s\")\n", n.c_str());
    std::transform(n.begin(), n.end(), n.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (n.find("kernel32") != std::string::npos) { ret_stdcall(ctx, 1, 0x76000000u); return; }
    if (n.find("user32") != std::string::npos)   { ret_stdcall(ctx, 1, 0x75000000u); return; }
    if (n.find("d3d9") != std::string::npos)     { ret_stdcall(ctx, 1, 0x74000000u); return; }
    if (n.find("xinput") != std::string::npos)   { ret_stdcall(ctx, 1, 0x73000000u); return; }
    ret_stdcall(ctx, 1, 0);
}

void k32_LoadLibraryW(X86Context& ctx, uint8_t* base) {
    std::string n = read_wstr(base, arg(ctx, base, 0));
    DS1_DLOG("[DS1-K32] LoadLibraryW(\"%s\")\n", n.c_str());
    std::transform(n.begin(), n.end(), n.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (n.find("kernel32") != std::string::npos) { ret_stdcall(ctx, 1, 0x76000000u); return; }
    if (n.find("user32") != std::string::npos)   { ret_stdcall(ctx, 1, 0x75000000u); return; }
    if (n.find("d3d9") != std::string::npos)     { ret_stdcall(ctx, 1, 0x74000000u); return; }
    if (n.find("xinput") != std::string::npos)   { ret_stdcall(ctx, 1, 0x73000000u); return; }
    ret_stdcall(ctx, 1, 0);
}

void k32_FreeLibrary(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 1, 1); }

uint32_t g_k32_proc_vt = 0;

void k32_dynamic_proc_dispatch(X86Context& ctx, uint8_t* base, uint32_t id) {
    switch (id) {
        case 0: // EncodePointer(ptr) -> ptr
        case 1: // DecodePointer(ptr) -> ptr
            ret_stdcall(ctx, 1, arg(ctx, base, 0));
            return;
        case 2: // FlsAlloc(cb) -> TlsAlloc()
            ret_stdcall(ctx, 1, dfd::rt::KernelState::instance().tls_alloc());
            return;
        case 3: // FlsFree(idx) -> TlsFree(idx)
            ret_stdcall(ctx, 1, dfd::rt::KernelState::instance().tls_free(arg(ctx, base, 0)) ? 1u : 0u);
            return;
        case 4: // FlsGetValue(idx) -> TlsGetValue(idx)
            ret_stdcall(ctx, 1, dfd::rt::KernelState::instance().tls_get(arg(ctx, base, 0)));
            return;
        case 5: // FlsSetValue(idx, val) -> TlsSetValue(idx, val)
            ret_stdcall(ctx, 2, dfd::rt::KernelState::instance().tls_set(arg(ctx, base, 0), arg(ctx, base, 1)) ? 1u : 0u);
            return;
        case 6: // IsProcessorFeaturePresent(feat) -> SSE/SSE2=1
            ret_stdcall(ctx, 1, 1);
            return;
        default:
            ret_stdcall(ctx, 0, 0);
            return;
    }
}

void k32_GetProcAddress(X86Context& ctx, uint8_t* base) {
    uint32_t mod = arg(ctx, base, 0);
    uint32_t name_va = arg(ctx, base, 1);
    std::string fname = (name_va > 0xFFFFu) ? read_cstr(base, name_va) : ("#" + std::to_string(name_va));
    if (!g_k32_proc_vt) {
        g_k32_proc_vt = alloc_com_vtable(base, 8, k32_dynamic_proc_dispatch, 0);
    }
    if (fname == "EncodePointer") { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 0)); return; }
    if (fname == "DecodePointer") { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 4)); return; }
    if (fname == "FlsAlloc")      { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 8)); return; }
    if (fname == "FlsFree")       { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 12)); return; }
    if (fname == "FlsGetValue")   { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 16)); return; }
    if (fname == "FlsSetValue")   { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 20)); return; }
    if (fname == "IsProcessorFeaturePresent") { ret_stdcall(ctx, 2, rd32(base, g_k32_proc_vt + 24)); return; }
    DS1_DLOG("[DS1-K32] GetProcAddress(0x%08X, \"%s\") -> 0\n", mod, fname.c_str());
    ret_stdcall(ctx, 2, 0);
}

void k32_GetSystemInfo(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    if (p) {
        std::memset(base + p, 0, 36);
        wr32(base, p + 4, 4096);          // dwPageSize
        wr32(base, p + 8, 0x00010000u);   // lpMinimumApplicationAddress
        wr32(base, p + 12, 0x7FFEFFFFu);  // lpMaximumApplicationAddress
        wr32(base, p + 16, 0x0Fu);        // dwActiveProcessorMask
        wr32(base, p + 20, 4);            // dwNumberOfProcessors
        wr32(base, p + 24, 586);          // dwProcessorType
        wr32(base, p + 28, 65536);        // dwAllocationGranularity
    }
    ret_stdcall(ctx, 1, 0);
}

void k32_VirtualQuery(X86Context& ctx, uint8_t* base) {
    uint32_t addr = arg(ctx, base, 0);
    uint32_t buf  = arg(ctx, base, 1);
    uint32_t len  = arg(ctx, base, 2);
    if (buf && len >= 28) {
        std::memset(base + buf, 0, 28);
        wr32(base, buf + 0, addr & ~0xFFFu);
        wr32(base, buf + 4, addr & ~0xFFFu);
        wr32(base, buf + 8, 0x04);    // PAGE_READWRITE
        wr32(base, buf + 12, 0x10000);
        wr32(base, buf + 16, 0x1000); // MEM_COMMIT
        wr32(base, buf + 20, 0x04);
        wr32(base, buf + 24, 0x20000);// MEM_PRIVATE
        ret_stdcall(ctx, 3, 28);
        return;
    }
    ret_stdcall(ctx, 3, 0);
}

// Atomics
void k32_InterlockedIncrement(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    auto* a = reinterpret_cast<std::atomic<int32_t>*>(base + p);
    ret_stdcall(ctx, 1, static_cast<uint32_t>(a->fetch_add(1) + 1));
}
void k32_InterlockedDecrement(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    auto* a = reinterpret_cast<std::atomic<int32_t>*>(base + p);
    ret_stdcall(ctx, 1, static_cast<uint32_t>(a->fetch_sub(1) - 1));
}
void k32_InterlockedExchange(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    uint32_t v = arg(ctx, base, 1);
    auto* a = reinterpret_cast<std::atomic<uint32_t>*>(base + p);
    ret_stdcall(ctx, 2, a->exchange(v));
}
void k32_InterlockedExchangeAdd(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    uint32_t v = arg(ctx, base, 1);
    auto* a = reinterpret_cast<std::atomic<uint32_t>*>(base + p);
    ret_stdcall(ctx, 2, a->fetch_add(v));
}
void k32_InterlockedCompareExchange(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    uint32_t ex = arg(ctx, base, 1);
    uint32_t cmp = arg(ctx, base, 2);
    auto* a = reinterpret_cast<std::atomic<uint32_t>*>(base + p);
    uint32_t expected = cmp;
    a->compare_exchange_strong(expected, ex);
    ret_stdcall(ctx, 3, expected);
}

// Codepage / Unicode
void k32_GetACP(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 1252); }
void k32_GetOEMCP(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 437); }
void k32_GetConsoleCP(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 65001); }
void k32_GetConsoleOutputCP(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 65001); }
void k32_IsValidCodePage(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 1, 1); }
void k32_IsValidLocale(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 2, 1); }
void k32_GetUserDefaultLCID(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 0x0409); }
void k32_GetSystemDefaultLCID(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 0x0409); }
void k32_GetUserDefaultLangID(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 0x0409); }
void k32_GetSystemDefaultLangID(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, 0x0409); }

void k32_GetCPInfo(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 1);
    if (p) {
        std::memset(base + p, 0, 20);
        wr32(base, p, 1); // MaxCharSize = 1
        base[p + 4] = '?';
    }
    ret_stdcall(ctx, 2, 1);
}

void k32_MultiByteToWideChar(X86Context& ctx, uint8_t* base) {
    // Caminho quente (perfil Odin 3: ~5,7% da segunda thread do jogo): sem std::string por chamada.
    // Semantica igual a anterior: byte -> unidade UTF-16 (Latin-1), retorna o total copiado.
    uint32_t src_va = arg(ctx, base, 2);
    int32_t  src_len = static_cast<int32_t>(arg(ctx, base, 3));
    uint32_t dst_va = arg(ctx, base, 4);
    int32_t  dst_cap = static_cast<int32_t>(arg(ctx, base, 5));
    if (!src_va) { ret_stdcall(ctx, 6, 0); return; }
    const uint8_t* src = base + src_va;
    const size_t len = src_len < 0 ? std::strlen(reinterpret_cast<const char*>(src)) + 1u
                                   : static_cast<size_t>(src_len);
    if (dst_cap == 0 || !dst_va) {
        ret_stdcall(ctx, 6, static_cast<uint32_t>(len));
        return;
    }
    const size_t n = std::min(len, static_cast<size_t>(dst_cap < 0 ? 0 : dst_cap));
    uint8_t* dst = base + dst_va;
    for (size_t i = 0; i < n; ++i) {
        const uint16_t w = src[i];
        std::memcpy(dst + i * 2u, &w, 2);
    }
    ret_stdcall(ctx, 6, static_cast<uint32_t>(n));
}

void k32_WideCharToMultiByte(X86Context& ctx, uint8_t* base) {
    uint32_t src_va = arg(ctx, base, 2);
    int32_t  src_len = static_cast<int32_t>(arg(ctx, base, 3));
    uint32_t dst_va = arg(ctx, base, 4);
    int32_t  dst_cap = static_cast<int32_t>(arg(ctx, base, 5));
    if (!src_va) { ret_stdcall(ctx, 8, 0); return; }
    std::string s;
    if (src_len < 0) {
        s = read_wstr(base, src_va);
        s.push_back('\0');
    } else {
        s.reserve(static_cast<size_t>(src_len));
        for (int32_t i = 0; i < src_len; ++i) {
            uint16_t ch = rd16(base, src_va + static_cast<uint32_t>(i) * 2u);
            s.push_back(ch < 0x80 ? static_cast<char>(ch) : '?');
        }
    }
    if (dst_cap == 0 || !dst_va) {
        ret_stdcall(ctx, 8, static_cast<uint32_t>(s.size()));
        return;
    }
    int32_t n = std::min<int32_t>(static_cast<int32_t>(s.size()), dst_cap);
    std::memcpy(base + dst_va, s.data(), static_cast<size_t>(n));
    ret_stdcall(ctx, 8, static_cast<uint32_t>(n));
}

void k32_GetStringTypeW(X86Context& ctx, uint8_t* base) {
    uint32_t src = arg(ctx, base, 1);
    int32_t  cnt = static_cast<int32_t>(arg(ctx, base, 2));
    uint32_t dst = arg(ctx, base, 3);
    if (cnt < 0) cnt = static_cast<int32_t>(read_wstr(base, src).size()) + 1;
    for (int32_t i = 0; i < cnt; ++i) {
        uint16_t c = rd16(base, src + i * 2);
        uint16_t t = 0;
        if (c >= 'A' && c <= 'Z') t |= 0x0001 | 0x0100;
        if (c >= 'a' && c <= 'z') t |= 0x0002 | 0x0100;
        if (c >= '0' && c <= '9') t |= 0x0004;
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') t |= 0x0008;
        wr16(base, dst + i * 2, t);
    }
    ret_stdcall(ctx, 4, 1);
}

void k32_GetStringTypeA(X86Context& ctx, uint8_t* base) {
    uint32_t src = arg(ctx, base, 2);
    int32_t  cnt = static_cast<int32_t>(arg(ctx, base, 3));
    uint32_t dst = arg(ctx, base, 4);
    if (cnt < 0) cnt = static_cast<int32_t>(read_cstr(base, src).size()) + 1;
    for (int32_t i = 0; i < cnt; ++i) {
        uint8_t c = base[src + i];
        uint16_t t = 0;
        if (c >= 'A' && c <= 'Z') t |= 0x0001 | 0x0100;
        if (c >= 'a' && c <= 'z') t |= 0x0002 | 0x0100;
        if (c >= '0' && c <= '9') t |= 0x0004;
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') t |= 0x0008;
        wr16(base, dst + i * 2, t);
    }
    ret_stdcall(ctx, 5, 1);
}

void k32_LCMapStringW(X86Context& ctx, uint8_t* base) {
    uint32_t flags = arg(ctx, base, 1);
    uint32_t src = arg(ctx, base, 2);
    int32_t  slen = static_cast<int32_t>(arg(ctx, base, 3));
    uint32_t dst = arg(ctx, base, 4);
    int32_t  dcap = static_cast<int32_t>(arg(ctx, base, 5));
    if (slen < 0) slen = static_cast<int32_t>(read_wstr(base, src).size()) + 1;
    if (dcap == 0 || !dst) { ret_stdcall(ctx, 6, static_cast<uint32_t>(slen)); return; }
    int32_t n = std::min(slen, dcap);
    for (int32_t i = 0; i < n; ++i) {
        uint16_t c = rd16(base, src + i * 2);
        if ((flags & 0x0100u) && c >= 'A' && c <= 'Z') c += 32;
        if ((flags & 0x0200u) && c >= 'a' && c <= 'z') c -= 32;
        wr16(base, dst + i * 2, c);
    }
    ret_stdcall(ctx, 6, static_cast<uint32_t>(n));
}

void k32_LCMapStringA(X86Context& ctx, uint8_t* base) {
    uint32_t flags = arg(ctx, base, 1);
    uint32_t src = arg(ctx, base, 2);
    int32_t  slen = static_cast<int32_t>(arg(ctx, base, 3));
    uint32_t dst = arg(ctx, base, 4);
    int32_t  dcap = static_cast<int32_t>(arg(ctx, base, 5));
    if (slen < 0) slen = static_cast<int32_t>(read_cstr(base, src).size()) + 1;
    if (dcap == 0 || !dst) { ret_stdcall(ctx, 6, static_cast<uint32_t>(slen)); return; }
    int32_t n = std::min(slen, dcap);
    for (int32_t i = 0; i < n; ++i) {
        uint8_t c = base[src + i];
        if ((flags & 0x0100u) && c >= 'A' && c <= 'Z') c += 32;
        if ((flags & 0x0200u) && c >= 'a' && c <= 'z') c -= 32;
        base[dst + i] = c;
    }
    ret_stdcall(ctx, 6, static_cast<uint32_t>(n));
}

void k32_CompareStringW(X86Context& ctx, uint8_t* base) {
    std::string a = read_wstr(base, arg(ctx, base, 2));
    std::string b = read_wstr(base, arg(ctx, base, 4));
    int r = a.compare(b);
    ret_stdcall(ctx, 6, r < 0 ? 1u : (r > 0 ? 3u : 2u));
}
void k32_CompareStringA(X86Context& ctx, uint8_t* base) {
    std::string a = read_cstr(base, arg(ctx, base, 2));
    std::string b = read_cstr(base, arg(ctx, base, 4));
    int r = a.compare(b);
    ret_stdcall(ctx, 6, r < 0 ? 1u : (r > 0 ? 3u : 2u));
}
void k32_lstrcmpW(X86Context& ctx, uint8_t* base) {
    std::string a = read_wstr(base, arg(ctx, base, 0));
    std::string b = read_wstr(base, arg(ctx, base, 1));
    ret_stdcall(ctx, 2, static_cast<uint32_t>(a.compare(b)));
}

// Time
void k32_GetSystemTimeAsFileTime(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    if (p) {
        auto now = std::chrono::system_clock::now();
        uint64_t ns = std::chrono::duration_cast<std::chrono::nanoseconds>(now.time_since_epoch()).count();
        uint64_t ft = ns / 100ULL + 116444736000000000ULL;
        wr64(base, p, ft);
    }
    ret_stdcall(ctx, 1, 0);
}

void k32_GetLocalTime(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    if (p) {
        std::time_t t = std::time(nullptr);
        std::tm lt{};
        localtime_r(&t, &lt);
        wr16(base, p + 0, static_cast<uint16_t>(lt.tm_year + 1900));
        wr16(base, p + 2, static_cast<uint16_t>(lt.tm_mon + 1));
        wr16(base, p + 4, static_cast<uint16_t>(lt.tm_wday));
        wr16(base, p + 6, static_cast<uint16_t>(lt.tm_mday));
        wr16(base, p + 8, static_cast<uint16_t>(lt.tm_hour));
        wr16(base, p + 10, static_cast<uint16_t>(lt.tm_min));
        wr16(base, p + 12, static_cast<uint16_t>(lt.tm_sec));
        wr16(base, p + 14, 0);
    }
    ret_stdcall(ctx, 1, 0);
}

// Deslocamento do fuso do aparelho agora, em unidades de 100 ns (a leste de UTC = positivo).
static int64_t local_offset_ticks() {
    std::time_t t = std::time(nullptr);
    std::tm lt{};
    localtime_r(&t, &lt);
    return static_cast<int64_t>(lt.tm_gmtoff) * 10000000ll;
}
static uint64_t rd64(uint8_t* base, uint32_t va) {
    uint64_t v = 0;
    std::memcpy(&v, base + va, 8);
    return v;
}

void k32_FileTimeToSystemTime(X86Context& ctx, uint8_t* base) {
    const uint32_t ft = arg(ctx, base, 0), out = arg(ctx, base, 1);
    wintime::SystemTime st;
    static_assert(sizeof(st) == 16);
    const bool ok = ft && out && wintime::to_system(rd64(base, ft), st);
    if (ok) std::memcpy(base + out, &st, sizeof(st));
    else dfd::rt::KernelState::set_last_error(87u); // ERROR_INVALID_PARAMETER
    ret_stdcall(ctx, 2, ok ? 1 : 0);
}
void k32_SystemTimeToFileTime(X86Context& ctx, uint8_t* base) {
    const uint32_t in = arg(ctx, base, 0), out = arg(ctx, base, 1);
    wintime::SystemTime st;
    uint64_t ft = 0;
    if (in) std::memcpy(&st, base + in, sizeof(st));
    const bool ok = in && out && wintime::to_file(st, ft);
    if (ok) wr64(base, out, ft);
    else dfd::rt::KernelState::set_last_error(87u);
    ret_stdcall(ctx, 2, ok ? 1 : 0);
}
void k32_FileTimeToLocalFileTime(X86Context& ctx, uint8_t* base) {
    const uint32_t src = arg(ctx, base, 0), dst = arg(ctx, base, 1);
    if (src && dst) wr64(base, dst, rd64(base, src) + static_cast<uint64_t>(local_offset_ticks()));
    ret_stdcall(ctx, 2, 1);
}
void k32_LocalFileTimeToFileTime(X86Context& ctx, uint8_t* base) {
    const uint32_t src = arg(ctx, base, 0), dst = arg(ctx, base, 1);
    if (src && dst) wr64(base, dst, rd64(base, src) - static_cast<uint64_t>(local_offset_ticks()));
    ret_stdcall(ctx, 2, 1);
}
void k32_GetTimeZoneInformation(X86Context& ctx, uint8_t* base) {
    const uint32_t p = arg(ctx, base, 0);
    if (p) {
        // Bias em minutos (UTC = local + Bias), ja com o horario de verao de hoje; sem datas de troca.
        std::memset(base + p, 0, 172);
        wr32(base, p, static_cast<uint32_t>(static_cast<int32_t>(-local_offset_ticks() / 600000000ll)));
    }
    ret_stdcall(ctx, 1, 0); // TIME_ZONE_ID_UNKNOWN
}

// Files / Paths / INI (sincronizacao bidirecional com DarkSouls.ini!)
static std::string strip_trailing_slashes(std::string p) {
    while (p.size() > 1 && (p.back() == '/' || p.back() == '\\')) p.pop_back();
    return p;
}
void k32_GetFileAttributesA(X86Context& ctx, uint8_t* base) {
    std::string p = strip_trailing_slashes(resolve_game_path(read_cstr(base, arg(ctx, base, 0))));
    struct stat st{};
    if (stat(p.c_str(), &st) != 0) { ret_stdcall(ctx, 1, 0xFFFFFFFFu); return; }
    ret_stdcall(ctx, 1, S_ISDIR(st.st_mode) ? 0x10u : 0x80u);
}
void k32_GetFileAttributesW(X86Context& ctx, uint8_t* base) {
    std::string p = strip_trailing_slashes(resolve_game_path(read_wstr(base, arg(ctx, base, 0))));
    struct stat st{};
    if (stat(p.c_str(), &st) != 0) { ret_stdcall(ctx, 1, 0xFFFFFFFFu); return; }
    ret_stdcall(ctx, 1, S_ISDIR(st.st_mode) ? 0x10u : 0x80u);
}
void k32_GetFileType(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 1, 1); } // FILE_TYPE_DISK
static std::shared_ptr<dfd::rt::KernelObject> file_object(uint32_t h) {
    auto obj = dfd::rt::KernelState::instance().get_object(h);
    return (obj && obj->kind == dfd::rt::HandleKind::File && obj->fd >= 0) ? obj : nullptr;
}
void k32_FlushFileBuffers(X86Context& ctx, uint8_t* base) {
    auto f = file_object(arg(ctx, base, 0));
    // Console e pipes nao tem o que descarregar (EINVAL).
    const bool ok = !f || ::fsync(f->fd) == 0 || errno == EINVAL;
    if (!ok) dfd::rt::KernelState::set_last_error(29u); // ERROR_WRITE_FAULT
    ret_stdcall(ctx, 1, ok ? 1 : 0);
}
void k32_SetEndOfFile(X86Context& ctx, uint8_t* base) {
    auto f = file_object(arg(ctx, base, 0));
    const off_t pos = f ? ::lseek(f->fd, 0, SEEK_CUR) : -1;
    const bool ok = pos >= 0 && ::ftruncate(f->fd, pos) == 0;
    if (!ok) dfd::rt::KernelState::set_last_error(f ? 5u : 6u); // ERROR_ACCESS_DENIED / ERROR_INVALID_HANDLE
    ret_stdcall(ctx, 1, ok ? 1 : 0);
}
void k32_CloseHandle(X86Context& ctx, uint8_t* base) {
    const uint32_t h = arg(ctx, base, 0);
    std::string save;
    if (auto f = file_object(h); f && f->file_path.extension() == ".sl2" && (::fcntl(f->fd, F_GETFL) & O_ACCMODE) != O_RDONLY) {
        ::fsync(f->fd);
        save = f->file_path.string();
    }
    const bool ok = dfd::rt::KernelState::instance().close_handle(h);
    if (ok && !save.empty()) save_guard::on_save_written(save, save_copies_dir());
    ret_stdcall(ctx, 1, ok ? 1 : 0);
}
void k32_GetOverlappedResult(X86Context& ctx, uint8_t* base) {
    uint32_t ov = arg(ctx, base, 1);
    uint32_t xfer = ov ? rd32(base, ov + 4u) : 0u;
    if (uint32_t p = arg(ctx, base, 2)) wr32(base, p, xfer);
    ret_stdcall(ctx, 4, 1);
}
void k32_GetFileInformationByHandle(X86Context& ctx, uint8_t* base) {
    uint32_t h = arg(ctx, base, 0);
    uint32_t p = arg(ctx, base, 1);
    auto obj = dfd::rt::KernelState::instance().get_object(h);
    if (p) {
        std::memset(base + p, 0, 52);
        wr32(base, p + 0, 0x80u);
        if (obj && obj->kind == dfd::rt::HandleKind::File && obj->fd >= 0) {
            struct stat st{};
            if (::fstat(obj->fd, &st) == 0) {
                wr32(base, p + 0, S_ISDIR(st.st_mode) ? 0x10u : 0x80u);
                // Criacao (o Linux nao guarda; vale a modificacao), ultimo acesso, ultima gravacao.
                const uint64_t mt = wintime::from_unix(st.st_mtim.tv_sec, st.st_mtim.tv_nsec);
                wr64(base, p + 4, mt);
                wr64(base, p + 12, wintime::from_unix(st.st_atim.tv_sec, st.st_atim.tv_nsec));
                wr64(base, p + 20, mt);
                uint64_t sz = static_cast<uint64_t>(st.st_size);
                wr32(base, p + 32, static_cast<uint32_t>(sz >> 32));
                wr32(base, p + 36, static_cast<uint32_t>(sz & 0xFFFFFFFFu));
            }
        }
    }
    ret_stdcall(ctx, 2, 1);
}
void k32_CreateDirectoryW(X86Context& ctx, uint8_t* base) {
    std::string p = resolve_game_path(read_wstr(base, arg(ctx, base, 0)));
    std::error_code ec;
    fs::create_directories(p, ec);
    ret_stdcall(ctx, 2, 1);
}
void k32_DeleteFileA(X86Context& ctx, uint8_t* base) {
    std::string p = resolve_game_path(read_cstr(base, arg(ctx, base, 0)));
    std::error_code ec;
    ret_stdcall(ctx, 1, fs::remove(p, ec) ? 1u : 0u);
}
void k32_DeleteFileW(X86Context& ctx, uint8_t* base) {
    std::string p = resolve_game_path(read_wstr(base, arg(ctx, base, 0)));
    std::error_code ec;
    ret_stdcall(ctx, 1, fs::remove(p, ec) ? 1u : 0u);
}
void k32_RemoveDirectoryW(X86Context& ctx, uint8_t* base) { k32_DeleteFileW(ctx, base); }
void k32_MoveFileA(X86Context& ctx, uint8_t* base) {
    std::string a = resolve_game_path(read_cstr(base, arg(ctx, base, 0)));
    std::string b = resolve_game_path(read_cstr(base, arg(ctx, base, 1)));
    std::error_code ec;
    fs::rename(a, b, ec);
    ret_stdcall(ctx, 2, ec ? 0u : 1u);
}
void k32_MoveFileW(X86Context& ctx, uint8_t* base) {
    std::string a = resolve_game_path(read_wstr(base, arg(ctx, base, 0)));
    std::string b = resolve_game_path(read_wstr(base, arg(ctx, base, 1)));
    std::error_code ec;
    fs::rename(a, b, ec);
    ret_stdcall(ctx, 2, ec ? 0u : 1u);
}
void k32_GetFullPathNameA(X86Context& ctx, uint8_t* base) {
    std::string s = read_cstr(base, arg(ctx, base, 0));
    uint32_t cap = arg(ctx, base, 1);
    uint32_t buf = arg(ctx, base, 2);
    uint32_t len = write_cstr(base, buf, cap, s);
    ret_stdcall(ctx, 4, len);
}
void k32_GetFullPathNameW(X86Context& ctx, uint8_t* base) {
    std::string s = read_wstr(base, arg(ctx, base, 0));
    uint32_t cap = arg(ctx, base, 1);
    uint32_t buf = arg(ctx, base, 2);
    uint32_t len = write_wstr(base, buf, cap, s);
    ret_stdcall(ctx, 4, len);
}
void k32_GetTempPathW(X86Context& ctx, uint8_t* base) {
    uint32_t cap = arg(ctx, base, 0);
    uint32_t buf = arg(ctx, base, 1);
    // Caminho no estilo do guest: resolve_game_path() mapeia C:\tmp\ para <jogo>/tmp/. Devolver o caminho
    // absoluto do host fazia o jogo criar <jogo>/home/.../pc_source/tmp (raiz prefixada duas vezes).
    std::error_code ec;
    fs::create_directories(g_game_root_dir + "/tmp", ec);
    uint32_t len = write_wstr(base, buf, cap, "C:\\tmp\\");
    ret_stdcall(ctx, 2, len);
}
void k32_GetTempFileNameW(X86Context& ctx, uint8_t* base) {
    uint32_t out = arg(ctx, base, 3);
    write_wstr(base, out, 260, "C:\\tmp\\ds1_tmp.bin");
    ret_stdcall(ctx, 4, 1);
}
void k32_GetDriveTypeW(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 1, 3); } // DRIVE_FIXED
void k32_GetDiskFreeSpaceW(X86Context& ctx, uint8_t* base) {
    if (uint32_t p = arg(ctx, base, 1)) wr32(base, p, 8);
    if (uint32_t p = arg(ctx, base, 2)) wr32(base, p, 512);
    if (uint32_t p = arg(ctx, base, 3)) wr32(base, p, 1000000);
    if (uint32_t p = arg(ctx, base, 4)) wr32(base, p, 2000000);
    ret_stdcall(ctx, 5, 1);
}
void k32_GetDiskFreeSpaceExW(X86Context& ctx, uint8_t* base) {
    uint64_t gb4 = 4ULL * 1024 * 1024 * 1024;
    if (uint32_t p = arg(ctx, base, 1)) wr64(base, p, gb4);
    if (uint32_t p = arg(ctx, base, 2)) wr64(base, p, gb4 * 2);
    if (uint32_t p = arg(ctx, base, 3)) wr64(base, p, gb4);
    ret_stdcall(ctx, 4, 1);
}

static bool wildcard_match(const std::string& pat, const std::string& str) {
    size_t p = 0, s = 0, star = std::string::npos, match = 0;
    while (s < str.size()) {
        if (p < pat.size() && (pat[p] == '?' || std::tolower((unsigned char)pat[p]) == std::tolower((unsigned char)str[s]))) {
            ++p; ++s;
        } else if (p < pat.size() && pat[p] == '*') {
            star = p++; match = s;
        } else if (star != std::string::npos) {
            p = star + 1; s = ++match;
        } else {
            return false;
        }
    }
    while (p < pat.size() && pat[p] == '*') ++p;
    return p == pat.size();
}

static void fill_find_data_w(uint8_t* base, uint32_t data_va, const fs::path& full_path, const struct stat& st) {
    if (!data_va) return;
    std::memset(base + data_va, 0, 592);
    wr32(base, data_va + 0, S_ISDIR(st.st_mode) ? 0x10u : 0x80u);
    uint64_t sz = static_cast<uint64_t>(st.st_size);
    wr32(base, data_va + 28, static_cast<uint32_t>(sz >> 32));
    wr32(base, data_va + 32, static_cast<uint32_t>(sz & 0xFFFFFFFFu));
    write_wstr(base, data_va + 44, 260, full_path.filename().string());
}

void k32_FindFirstFileW(X86Context& ctx, uint8_t* base) {
    std::string pattern = read_wstr(base, arg(ctx, base, 0));
    uint32_t data_va = arg(ctx, base, 1);
    std::string resolved = strip_trailing_slashes(resolve_game_path(pattern));
    // Se nao tem wildcard, checa arquivo/diretorio exato
    if (resolved.find('*') == std::string::npos && resolved.find('?') == std::string::npos) {
        struct stat st{};
        if (stat(resolved.c_str(), &st) != 0) { ret_stdcall(ctx, 2, 0xFFFFFFFFu); return; }
        fill_find_data_w(base, data_va, fs::path(resolved), st);
        uint32_t h = g_next_find_handle.fetch_add(1);
        std::lock_guard<std::mutex> lk(g_find_mtx);
        g_find_handles[h] = FindHandle{};
        ret_stdcall(ctx, 2, h);
        return;
    }
    // Wildcard: varre diretorio pai
    fs::path rp(resolved);
    fs::path dir = rp.parent_path();
    std::string pat = rp.filename().string();
    FindHandle fh;
    std::error_code ec;
    if (fs::exists(dir, ec) && fs::is_directory(dir, ec)) {
        for (const auto& e : fs::directory_iterator(dir, ec)) {
            if (wildcard_match(pat, e.path().filename().string())) {
                fh.entries.push_back(e);
            }
        }
    }
    if (fh.entries.empty()) { ret_stdcall(ctx, 2, 0xFFFFFFFFu); return; }
    struct stat st{};
    stat(fh.entries[0].path().c_str(), &st);
    fill_find_data_w(base, data_va, fh.entries[0].path(), st);
    fh.idx = 1;
    uint32_t h = g_next_find_handle.fetch_add(1);
    std::lock_guard<std::mutex> lk(g_find_mtx);
    g_find_handles[h] = std::move(fh);
    ret_stdcall(ctx, 2, h);
}
void k32_FindFirstFileA(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 2, 0xFFFFFFFFu); }
void k32_FindNextFileA(X86Context& ctx, uint8_t*)  { ret_stdcall(ctx, 2, 0); }
void k32_FindNextFileW(X86Context& ctx, uint8_t* base) {
    uint32_t h = arg(ctx, base, 0);
    uint32_t data_va = arg(ctx, base, 1);
    std::lock_guard<std::mutex> lk(g_find_mtx);
    auto it = g_find_handles.find(h);
    if (it == g_find_handles.end() || it->second.idx >= it->second.entries.size()) {
        ret_stdcall(ctx, 2, 0);
        return;
    }
    const auto& e = it->second.entries[it->second.idx++];
    struct stat st{};
    stat(e.path().c_str(), &st);
    fill_find_data_w(base, data_va, e.path(), st);
    ret_stdcall(ctx, 2, 1);
}
void k32_FindClose(X86Context& ctx, uint8_t* base) {
    uint32_t h = arg(ctx, base, 0);
    std::lock_guard<std::mutex> lk(g_find_mtx);
    g_find_handles.erase(h);
    ret_stdcall(ctx, 1, 1);
}

// Sincronizacao bidirecional com DarkSouls.ini!
void k32_GetPrivateProfileIntW(X86Context& ctx, uint8_t* base) {
    std::string sec = read_wstr(base, arg(ctx, base, 0));
    std::string key = read_wstr(base, arg(ctx, base, 1));
    int32_t def_val = static_cast<int32_t>(arg(ctx, base, 2));
    std::string file = read_wstr(base, arg(ctx, base, 3));
    DS1_DLOG("[DS1-INI] GetPrivateProfileIntW([%s] %s, def=%d, file=%s)\n",
                 sec.c_str(), key.c_str(), def_val, file.c_str());

    int32_t val = def_val;
    if (key == "WindowMode") val = 1;
    else if (sec == "DisplaySettingFullScreen" && key == "Width") val = std::max(800, g_gfx_cfg.width);
    else if (sec == "DisplaySettingFullScreen" && key == "Height") val = std::max(450, g_gfx_cfg.height);
    else if (key == "Width") val = g_gfx_cfg.width;
    else if (key == "Height") val = g_gfx_cfg.height;
    else if (key == "Fullscreen") val = g_gfx_cfg.fullscreen ? 1 : 0;
    else if (key == "Antialiasing") val = g_gfx_cfg.antialiasing ? 1 : 0;
    else if (key == "Blur") val = g_gfx_cfg.motion_blur ? 1 : 0;
    else if (key == "RefreshRate") val = g_gfx_cfg.refresh_rate;
    else {
        // Chaves que o launcher nao controla: valor real do DarkSouls.ini, se existir.
        std::string s;
        if (ini_get_value(g_game_root_dir + "/DarkSouls.ini", sec, key, s) && !s.empty())
            val = static_cast<int32_t>(std::strtol(s.c_str(), nullptr, 10));
    }
    ret_stdcall(ctx, 4, static_cast<uint32_t>(val));
}

void k32_WritePrivateProfileSectionW(X86Context& ctx, uint8_t* base) {
    std::string sec = read_wstr(base, arg(ctx, base, 0));
    uint32_t str_va = arg(ctx, base, 1);
    std::string file = read_wstr(base, arg(ctx, base, 2));
    // Section string e lista de "Key=Val\0Key2=Val2\0\0" em UTF-16LE
    if (str_va) {
        std::vector<std::pair<std::string, std::string>> entries;
        uint32_t cur = str_va;
        while (rd16(base, cur) != 0) {
            std::string line = read_wstr(base, cur);
            cur += static_cast<uint32_t>(line.size() + 1) * 2u;
            auto eq = line.find('=');
            if (eq == std::string::npos) continue;
            std::string k = line.substr(0, eq);
            std::string sv = line.substr(eq + 1);
            entries.emplace_back(k, sv);
            int v = std::atoi(sv.c_str());
            if (k == "Width" && v >= 320 && sec != "DisplaySettingFullScreen") g_gfx_cfg.width = v;
            else if (k == "Height" && v >= 240 && sec != "DisplaySettingFullScreen") g_gfx_cfg.height = v;
            else if (k == "Fullscreen") g_gfx_cfg.fullscreen = (v != 0);
            else if (k == "Antialiasing") g_gfx_cfg.antialiasing = (v != 0);
            else if (k == "Blur") g_gfx_cfg.motion_blur = (v != 0);
            else if (k == "RefreshRate" && v >= 30) g_gfx_cfg.refresh_rate = v;
        }
        // Semantica Win32: substitui so esta secao; o launcher le o arquivo e reflete a mudanca.
        ini_replace_section(g_game_root_dir + "/DarkSouls.ini", sec, entries);
    }
    DS1_DLOG("[DS1-INI] WritePrivateProfileSectionW([%s], file=%s) -> synced %dx%d AA=%d Blur=%d\n",
                 sec.c_str(), file.c_str(), g_gfx_cfg.width, g_gfx_cfg.height,
                 g_gfx_cfg.antialiasing ? 1 : 0, g_gfx_cfg.motion_blur ? 1 : 0);
    ret_stdcall(ctx, 3, 1);
}

// Threads / Sync W variants / Misc
void k32_CreateEventW(X86Context& ctx, uint8_t* base) {
    bool manual = arg(ctx, base, 1) != 0;
    bool initial = arg(ctx, base, 2) != 0;
    uint32_t h = dfd::rt::KernelState::instance().create_event(manual, initial, "");
    ret_stdcall(ctx, 4, h);
}
void k32_CreateMutexW(X86Context& ctx, uint8_t* base) {
    bool owned = arg(ctx, base, 1) != 0;
    uint32_t h = dfd::rt::KernelState::instance().create_mutex(owned, "");
    ret_stdcall(ctx, 3, h);
}
void k32_CreateSemaphoreW(X86Context& ctx, uint8_t* base) {
    int32_t init_c = static_cast<int32_t>(arg(ctx, base, 1));
    int32_t max_c  = static_cast<int32_t>(arg(ctx, base, 2));
    uint32_t h = dfd::rt::KernelState::instance().create_semaphore(init_c, max_c, "");
    ret_stdcall(ctx, 4, h);
}
void k32_OutputDebugStringA_ds1(X86Context& ctx, uint8_t* base) {
    std::string s = read_cstr(base, arg(ctx, base, 0));
    uint32_t ret0 = rd32(base, ctx.esp);
    uint32_t ret1 = rd32(base, ctx.esp + 8);
    uint32_t ret2 = rd32(base, ctx.esp + 12);
    uint32_t ret3 = rd32(base, ctx.esp + 16);
    DS1_DLOG("[DS1-OUTDBG] (ret=0x%08X ebp=0x%08X st=%08X,%08X,%08X) %s\n",
                 ret0, ctx.ebp, ret1, ret2, ret3, s.c_str());
    ret_stdcall(ctx, 1, 0);
}
void k32_OutputDebugStringW(X86Context& ctx, uint8_t* base) {
    std::string s = read_wstr(base, arg(ctx, base, 0));
    if (!s.empty()) DS1_DLOG("[DS1-DBG] %s", s.c_str());
    ret_stdcall(ctx, 1, 0);
}
void k32_MulDiv(X86Context& ctx, uint8_t* base) {
    int64_t a = static_cast<int32_t>(arg(ctx, base, 0));
    int64_t b = static_cast<int32_t>(arg(ctx, base, 1));
    int64_t c = static_cast<int32_t>(arg(ctx, base, 2));
    ret_stdcall(ctx, 3, c ? static_cast<uint32_t>((a * b) / c) : 0xFFFFFFFFu);
}

void k32_ResumeThread(X86Context& ctx, uint8_t* base) {
    uint32_t h = arg(ctx, base, 0);
    ret_stdcall(ctx, 1, dfd::rt::KernelState::instance().resume_guest_thread(h));
}

template <uint32_t NArgs, uint32_t RetVal = 0>
void stdcall_stub(X86Context& ctx, uint8_t*) {
    ret_stdcall(ctx, NArgs, RetVal);
}

// ============================================================================
// USER32 HLE (36 imports)
// ============================================================================
uint32_t g_wndproc_va = 0;
int g_init_msgs_sent = 0;

void u32_CreateWindowExW(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 12, g_hwnd_main); }
void u32_RegisterClassExW(X86Context& ctx, uint8_t* base) {
    uint32_t wc = arg(ctx, base, 0);
    if (wc) {
        g_wndproc_va = rd32(base, wc + 8u); // WNDCLASSEXW::lpfnWndProc
        DS1_DLOG("[DS1-U32] RegisterClassExW lpfnWndProc=0x%08X\n", g_wndproc_va);
    }
    ret_stdcall(ctx, 1, 0xC001);
}
constexpr uint32_t kHwndDesktop = 0x00010000u;
void u32_GetDesktopWindow(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, kHwndDesktop); }
void u32_GetAsyncKeyState(X86Context& ctx, uint8_t* base) {
    uint32_t vk = arg(ctx, base, 0) & 0xFFu;
    uint64_t until = g_vk_down_until_ms[vk].load(std::memory_order_relaxed);
    uint32_t res = (until > now_ms_monotonic()) ? 0x8001u : 0u;
    ret_stdcall(ctx, 1, res);
}
void u32_GetKeyboardState(X86Context& ctx, uint8_t* base) {
    uint32_t buf = arg(ctx, base, 0);
    if (buf) {
        std::memset(base + buf, 0, 256);
        uint64_t now = now_ms_monotonic();
        for (int vk = 0; vk < 256; ++vk) {
            if (g_vk_down_until_ms[vk].load(std::memory_order_relaxed) > now) {
                base[buf + vk] = 0x80u;
            }
        }
    }
    ret_stdcall(ctx, 1, 1);
}
void u32_GetKeyState(X86Context& ctx, uint8_t* base) { u32_GetAsyncKeyState(ctx, base); }
void u32_GetForegroundWindow(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, 0, g_hwnd_main); }
void u32_GetClientRect(X86Context& ctx, uint8_t* base) {
    uint32_t hwnd = arg(ctx, base, 0);
    uint32_t rc = arg(ctx, base, 1);
    if (rc) {
        const bool is_desktop = (hwnd == kHwndDesktop || hwnd == 0);
        const uint32_t w = is_desktop ? static_cast<uint32_t>(std::max(1920, g_gfx_cfg.width))
                                      : static_cast<uint32_t>(g_gfx_cfg.width);
        const uint32_t h = is_desktop ? static_cast<uint32_t>(std::max(1080, g_gfx_cfg.height))
                                      : static_cast<uint32_t>(g_gfx_cfg.height);
        wr32(base, rc + 0, 0);
        wr32(base, rc + 4, 0);
        wr32(base, rc + 8, w);
        wr32(base, rc + 12, h);
    }
    ret_stdcall(ctx, 2, 1);
}
void u32_GetWindowRect(X86Context& ctx, uint8_t* base) { u32_GetClientRect(ctx, base); }
void u32_PeekMessageW(X86Context& ctx, uint8_t* base) {
    static int cnt = 0;
    if (++cnt == 1 || cnt == 60 || cnt == 120) {
        auto& rt = dfd::rt::Runtime::instance();
        DS1_DLOG("[DS1-U32] PeekMessageW #%d EIP=0x%08X traps=%llu missing=%llu\n",
                     cnt, ctx.eip_atual,
                     static_cast<unsigned long long>(rt.trap_count()),
                     static_cast<unsigned long long>(rt.missing_api_count()));
    }
    uint32_t msg_va = arg(ctx, base, 0);
    uint32_t remove_flags = arg(ctx, base, 4);
    QueuedWinMsg m{};
    bool has = false;
    {
        std::lock_guard<std::mutex> lk(g_msg_mtx);
        if (!g_msg_queue.empty()) {
            m = g_msg_queue.front();
            if (remove_flags & 1u) g_msg_queue.erase(g_msg_queue.begin());
            has = true;
        }
    }
    if (has && msg_va) {
        wr32(base, msg_va + 0, g_hwnd_main);
        wr32(base, msg_va + 4, m.msg);
        wr32(base, msg_va + 8, m.wparam);
        wr32(base, msg_va + 12, m.lparam);
        wr32(base, msg_va + 16, 0);
        wr32(base, msg_va + 20, 0);
        wr32(base, msg_va + 24, 0);
        ret_stdcall(ctx, 5, 1);
        return;
    }
    ret_stdcall(ctx, 5, 0);
}
void u32_DispatchMessageW(X86Context& ctx, uint8_t* base) {
    uint32_t msg_va = arg(ctx, base, 0);
    uint32_t res = 0;
    if (msg_va && g_wndproc_va) {
        uint32_t hwnd = rd32(base, msg_va + 0);
        uint32_t msg  = rd32(base, msg_va + 4);
        uint32_t wp   = rd32(base, msg_va + 8);
        uint32_t lp   = rd32(base, msg_va + 12);
        // Invoca WndProc(hwnd, msg, wp, lp) em stdcall preservando contexto
        X86Context sub = ctx;
        sub.esp -= 24u;
        wr32(base, sub.esp + 0,  0xDEAD0001u);
        wr32(base, sub.esp + 4,  hwnd);
        wr32(base, sub.esp + 8,  msg);
        wr32(base, sub.esp + 12, wp);
        wr32(base, sub.esp + 16, lp);
        dfd::rt::Runtime::instance().dispatch_icall(sub, base, g_wndproc_va);
        res = sub.eax;
    }
    ret_stdcall(ctx, 1, res);
}
void u32_GetMessageW(X86Context& ctx, uint8_t* base) {
    uint32_t msg_va = arg(ctx, base, 0);
    QueuedWinMsg m{};
    bool has = false;
    {
        std::lock_guard<std::mutex> lk(g_msg_mtx);
        if (!g_msg_queue.empty()) {
            m = g_msg_queue.front();
            g_msg_queue.erase(g_msg_queue.begin());
            has = true;
        }
    }
    if (msg_va) {
        std::memset(base + msg_va, 0, 28);
        if (has) {
            wr32(base, msg_va + 0, g_hwnd_main);
            wr32(base, msg_va + 4, m.msg);
            wr32(base, msg_va + 8, m.wparam);
            wr32(base, msg_va + 12, m.lparam);
        }
    }
    if (!has) usleep(1000);
    ret_stdcall(ctx, 4, (has && m.msg == 0x0012u) ? 0u : 1u);
}
void u32_PostQuitMessage(X86Context& ctx, uint8_t* base) {
    uint32_t exit_code = arg(ctx, base, 0);
    {
        std::lock_guard<std::mutex> lk(g_msg_mtx);
        g_msg_queue.push_back(QueuedWinMsg{0x0012u /* WM_QUIT */, exit_code, 0u});
    }
    ret_stdcall(ctx, 1, 0);
}
void u32_MessageBoxW(X86Context& ctx, uint8_t* base) {
    std::string text = read_wstr(base, arg(ctx, base, 1));
    std::string cap  = read_wstr(base, arg(ctx, base, 2));
    std::fprintf(stderr, "[DS1-MSGBOX] %s: %s\n", cap.c_str(), text.c_str());
    ret_stdcall(ctx, 4, 1); // IDOK
}
void u32_wsprintfW(X86Context& ctx, uint8_t* base) {
    // cdecl! escreve string vazia ou formato basico
    uint32_t dst = arg(ctx, base, 0);
    std::string fmt = read_wstr(base, arg(ctx, base, 1));
    uint32_t len = write_wstr(base, dst, 256, fmt);
    ret_cdecl(ctx, len);
}

// ============================================================================
// SHELL32 / ADVAPI32 / OLE32 / OLEAUT32 / WINMM / DINPUT8 / WS2_32
// ============================================================================
void advapi_GetUserNameW(X86Context& ctx, uint8_t* base) {
    uint32_t buf = arg(ctx, base, 0);
    uint32_t len_va = arg(ctx, base, 1);
    uint32_t cap = len_va ? rd32(base, len_va) : 0;
    uint32_t n = write_wstr(base, buf, cap, "Player");
    if (len_va) wr32(base, len_va, n + 1);
    ret_stdcall(ctx, 2, 1);
}

void shell32_SHGetFolderPathW(X86Context& ctx, uint8_t* base) {
    uint32_t out = arg(ctx, base, 4);
    std::error_code ec;
    fs::create_directories(save_dir(), ec);
    write_wstr(base, out, 260, "C:\\saves");
    ret_stdcall(ctx, 5, 0); // S_OK
}

void shell32_CommandLineToArgvW(X86Context& ctx, uint8_t* base) {
    uint32_t argc_va = arg(ctx, base, 1);
    if (argc_va) wr32(base, argc_va, 1);
    uint32_t argv = alloc_guest_buf(16);
    ensure_process_strings(base);
    wr32(base, argv, g_cmdline_w_va);
    wr32(base, argv + 4, 0);
    ret_stdcall(ctx, 2, argv);
}

void ole32_CoTaskMemAlloc(X86Context& ctx, uint8_t* base) {
    uint32_t sz = arg(ctx, base, 0);
    ret_stdcall(ctx, 1, alloc_guest_buf(sz ? sz : 16));
}
uint32_t g_inet_ntoa_va = 0;
void ws2_inet_ntoa(X86Context& ctx, uint8_t* base) {
    uint32_t ip = arg(ctx, base, 0);
    if (!g_inet_ntoa_va) g_inet_ntoa_va = alloc_guest_buf(32);
    char buf[32];
    std::snprintf(buf, sizeof(buf), "%u.%u.%u.%u",
                  ip & 0xFFu, (ip >> 8) & 0xFFu, (ip >> 16) & 0xFFu, (ip >> 24) & 0xFFu);
    write_cstr(base, g_inet_ntoa_va, 32, buf);
    ret_stdcall(ctx, 1, g_inet_ntoa_va);
}

void ole32_CoTaskMemFree(X86Context& ctx, uint8_t* base) {
    uint32_t p = arg(ctx, base, 0);
    if (p) dfd::rt::KernelState::instance().process_heap().free(p);
    ret_stdcall(ctx, 1, 0);
}

// ============================================================================
// DirectInput8 (IDirectInput8 + IDirectInputDevice8)
// ============================================================================
uint32_t g_vt_dinput8 = 0;
uint32_t g_vt_dinput_dev = 0;

void dinput_dev_dispatch(X86Context& ctx, uint8_t* base, uint32_t slot) {
    // IDirectInputDevice8A/W stdcall arg counts (including this):
    // 0:QI(3) 1:AddRef(1) 2:Release(1) 3:GetCapabilities(2) 4:EnumObjects(4)
    // 5:GetProperty(3) 6:SetProperty(3) 7:Acquire(1) 8:Unacquire(1)
    // 9:GetDeviceState(3) 10:GetDeviceData(5) 11:SetDataFormat(2)
    // 12:SetEventNotification(2) 13:SetCooperativeLevel(3) 14:GetObjectInfo(4)
    // 15:GetDeviceInfo(2) 16:RunControlPanel(3) 17:Initialize(4) 18:CreateEffect(5)
    // 19:EnumEffects(4) 20:GetEffectInfo(3) 21:GetForceFeedbackState(2)
    // 22:SendForceFeedbackCommand(2) 23:EnumCreatedEffectObjects(4) 24:Escape(2)
    // 25:Poll(1) 26:SendDeviceData(5)
    static const uint8_t kArgs[28] = {
        3,1,1,2,4, 3,3,1,1, 3,5,2, 2,3,4, 2,3,4,5, 4,3,2, 2,4,2, 1,5,1
    };
    uint32_t nargs = (slot < 28) ? kArgs[slot] : 1;
    if (slot == 1) { ret_stdcall(ctx, 1, 2); return; }
    if (slot == 2) { ret_stdcall(ctx, 1, 1); return; }
    if (slot == 9) { // GetDeviceState(this, cbData, lpvData)
        uint32_t sz = arg(ctx, base, 1);
        uint32_t dst = arg(ctx, base, 2);
        if (dst && sz) {
            std::memset(base + dst, 0, sz);
            if (sz == 256u) {
                uint64_t now = now_ms_monotonic();
                if (g_vk_down_until_ms[0x1B].load(std::memory_order_relaxed) > now) base[dst + 0x01] = 0x80u; // DIK_ESCAPE
                if (g_vk_down_until_ms[0x0D].load(std::memory_order_relaxed) > now) base[dst + 0x1C] = 0x80u; // DIK_RETURN
                if (g_vk_down_until_ms[0x08].load(std::memory_order_relaxed) > now) base[dst + 0x0E] = 0x80u; // DIK_BACK
                if (g_vk_down_until_ms[0x20].load(std::memory_order_relaxed) > now) base[dst + 0x39] = 0x80u; // DIK_SPACE
                static constexpr uint8_t kAlphaDik[26] = {
                    0x1E, 0x30, 0x2E, 0x20, 0x12, 0x21, 0x22, 0x23, 0x17, 0x24, 0x25, 0x26, 0x32,
                    0x31, 0x18, 0x19, 0x10, 0x13, 0x1F, 0x14, 0x16, 0x2F, 0x11, 0x2D, 0x15, 0x2C
                };
                for (int i = 0; i < 26; ++i) {
                    if (g_vk_down_until_ms['A' + i].load(std::memory_order_relaxed) > now) {
                        base[dst + kAlphaDik[i]] = 0x80u;
                    }
                }
                static constexpr uint8_t kDigitDik[10] = {
                    0x0B, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A
                };
                for (int i = 0; i < 10; ++i) {
                    if (g_vk_down_until_ms['0' + i].load(std::memory_order_relaxed) > now) {
                        base[dst + kDigitDik[i]] = 0x80u;
                    }
                }
            }
        }
        ret_stdcall(ctx, 3, 0);
        return;
    }
    if (slot == 10) { // GetDeviceData(this, cbObj, rgdod, pdwInOut, flags) -> 0 eventos
        if (uint32_t p = arg(ctx, base, 3)) wr32(base, p, 0);
        ret_stdcall(ctx, 5, 0);
        return;
    }
    ret_stdcall(ctx, nargs, 0); // DI_OK
}

void dinput8_dispatch(X86Context& ctx, uint8_t* base, uint32_t slot) {
    // IDirectInput8A/W: 0:QI(3) 1:AddRef(1) 2:Release(1) 3:CreateDevice(4)
    // 4:EnumDevices(5) 5:GetDeviceStatus(2) 6:RunControlPanel(3) 7:Initialize(3)
    // 8:FindDevice(4) 9:EnumDevicesBySemantics(5) 10:ConfigureDevices(5)
    static const uint8_t kArgs[12] = { 3,1,1,4, 5,2,3,3, 4,5,5,1 };
    uint32_t nargs = (slot < 12) ? kArgs[slot] : 1;
    if (slot == 1) { ret_stdcall(ctx, 1, 2); return; }
    if (slot == 2) { ret_stdcall(ctx, 1, 1); return; }
    if (slot == 3) { // CreateDevice(this, rguid, lplpDirectInputDevice, pUnkOuter)
        uint32_t out = arg(ctx, base, 2);
        if (out) wr32(base, out, alloc_com_object(base, g_vt_dinput_dev, 16));
        ret_stdcall(ctx, 4, 0);
        return;
    }
    ret_stdcall(ctx, nargs, 0); // DI_OK
}

void dinput8_Create(X86Context& ctx, uint8_t* base) {
    // DirectInput8Create(hinst, dwVersion, riidltf, ppvOut, punkOuter) -> 5 args
    if (!g_vt_dinput8) {
        g_vt_dinput8 = alloc_com_vtable(base, 12, dinput8_dispatch, 0);
        g_vt_dinput_dev = alloc_com_vtable(base, 28, dinput_dev_dispatch, 0);
    }
    uint32_t out = arg(ctx, base, 3);
    uint32_t obj = alloc_com_object(base, g_vt_dinput8, 16);
    if (out) wr32(base, out, obj);
    DS1_DLOG("[DS1-DINPUT8] DirectInput8Create -> 0x%08X (DI_OK)\n", obj);
    ret_stdcall(ctx, 5, 0);
}

} // namespace

// ============================================================================
// XInput1_3 Gamepad State (ligado a TouchControlsView + gamepad fisico Android)
// ============================================================================
struct Ds1GamepadState {
    std::atomic<uint32_t> packet{1};
    std::atomic<uint16_t> buttons{0};
    std::atomic<uint8_t>  lt{0};
    std::atomic<uint8_t>  rt{0};
    std::atomic<int16_t>  lx{0};
    std::atomic<int16_t>  ly{0};
    std::atomic<int16_t>  rx{0};
    std::atomic<int16_t>  ry{0};
};
Ds1GamepadState g_pad;

void ds1_xinput_GetState(X86Context& ctx, uint8_t* base) {
    static int xcnt = 0;
    if (++xcnt == 1 || xcnt == 120) {
        DS1_DLOG("[DS1-XINPUT] #%d tid=%u EIP=0x%08X\n", xcnt, dfd::rt::KernelState::current_thread_id(), ctx.eip_atual);
    }
    uint32_t idx = arg(ctx, base, 0);
    uint32_t ptr = arg(ctx, base, 1);
    if (idx == 0 && ptr != 0) {
        wr32(base, ptr + 0,  g_pad.packet.load(std::memory_order_relaxed));
        wr16(base, ptr + 4,  g_pad.buttons.load(std::memory_order_relaxed));
        base[ptr + 6] = g_pad.lt.load(std::memory_order_relaxed);
        base[ptr + 7] = g_pad.rt.load(std::memory_order_relaxed);
        wr16(base, ptr + 8,  static_cast<uint16_t>(g_pad.lx.load(std::memory_order_relaxed)));
        wr16(base, ptr + 10, static_cast<uint16_t>(g_pad.ly.load(std::memory_order_relaxed)));
        wr16(base, ptr + 12, static_cast<uint16_t>(g_pad.rx.load(std::memory_order_relaxed)));
        wr16(base, ptr + 14, static_cast<uint16_t>(g_pad.ry.load(std::memory_order_relaxed)));
        ret_stdcall(ctx, 2, 0); // ERROR_SUCCESS
        return;
    }
    ret_stdcall(ctx, 2, 1167u); // ERROR_DEVICE_NOT_CONNECTED
}

void ds1_k32_QueryPerformanceCounter(X86Context& ctx, uint8_t* base) {
    const uint32_t ptr = arg(ctx, base, 0);
    if (ptr) {
        uint64_t v = dfd::rt::KernelState::qpc_now();
        std::memcpy(base + ptr, &v, 8);
    }
    static std::mutex prof_mtx;
    static std::unordered_map<uint32_t, uint32_t> hist;
    static auto t0 = std::chrono::steady_clock::now();
    static uint32_t total = 0;
    if (g_ds1_debug && dfd::rt::KernelState::current_thread_id() == 1) {
        std::lock_guard<std::mutex> lk(prof_mtx);
        ++hist[rd32(base, ctx.esp + 0x10u)];
        ++total;
        auto now = std::chrono::steady_clock::now();
        if (now - t0 > std::chrono::seconds(5)) {
            std::vector<std::pair<uint32_t, uint32_t>> v(hist.begin(), hist.end());
            std::sort(v.begin(), v.end(), [](auto& a, auto& b) { return a.second > b.second; });
            std::fprintf(stderr, "[DS1-QPC-PROF] main-thread QPC calls/5s=%u top:", total);
            for (size_t i = 0; i < v.size() && i < 5; ++i) std::fprintf(stderr, " 0x%08X(%u)", v[i].first, v[i].second);
            std::fprintf(stderr, "\n");
            hist.clear(); total = 0; t0 = now;
        }
    }
    ret_stdcall(ctx, 1, 1);
}

void ds1_k32_Sleep(X86Context& ctx, uint8_t* base) {
    uint32_t ms = arg(ctx, base, 0);
    if (g_ds1_debug && dfd::rt::KernelState::current_thread_id() == 1) {
        static uint32_t main_sleeps = 0;
        if ((++main_sleeps % 300) == 1) {
            std::fprintf(stderr, "[DS1-MAIN-SLEEP] ms=%u ret=0x%08X ret2=0x%08X n=%u\n", ms, rd32(base, ctx.esp), rd32(base, ctx.esp + 4), main_sleeps);
        }
    }
    static thread_local int tl_sleeps = 0;
    if (g_ds1_debug && ++tl_sleeps == 200) {
        std::fprintf(stderr, "[DS1-SLEEP-200] tid=%u ms=%u EIP=0x%08X stack:",
                     dfd::rt::KernelState::current_thread_id(), ms, ctx.eip_atual);
        for (uint32_t off = 0; off < 0x100u; off += 4u) {
            uint32_t v = rd32(base, ctx.esp + off);
            if (v >= 0x00401000u && v < 0x010CC000u) std::fprintf(stderr, " 0x%08X", v);
        }
        std::fprintf(stderr, "\n");
    }
    // P14: com o limite de 30 FPS o CSFlipper::WaitForNextFrame dorme ate faltarem 17 ms e gira o resto em Sleep(0), que no
    // Android volta na hora: meio quadro de um nucleo no maximo. So nesse ponto a espera dorme, e so ate perto do prazo, que
    // o jogo tem em esi:ebx (unidades do QueryPerformanceCounter). Ele conta cada quadro a partir do anterior: dormir em
    // passos fixos atrasava 0,2 ms por quadro e repetia 25 imagens por minuto. O fim da espera continua girando.
    // Relato de pedrimhp777-oss na issue #27 (19% do tempo de CPU). DS1_PC_ESPERA_US = folga; 0 volta a girar tudo.
    constexpr uint32_t kFrameWaitSpin = 0x00645700u;
    if (ms == 0 && rd32(base, ctx.esp) == kFrameWaitSpin) {
        static const int64_t margin_us = [] {
            const char* v = std::getenv("DS1_PC_ESPERA_US");
            return v && *v ? int64_t(std::strtol(v, nullptr, 10)) : int64_t(1000);
        }();
        const uint64_t deadline = (uint64_t(ctx.esi) << 32) | ctx.ebx;
        const uint64_t now = dfd::rt::KernelState::qpc_now();
        const uint64_t freq = dfd::rt::KernelState::qpc_freq();
        // Fora de 0 a 40 ms o valor nao e um prazo de quadro: gira como antes.
        int64_t left_us = 0;
        if (deadline > now && deadline - now < freq / 25) left_us = int64_t((deadline - now) * 1000000u / freq);
        if (margin_us > 0 && left_us > margin_us) std::this_thread::sleep_for(std::chrono::microseconds(left_us - margin_us));
        else std::this_thread::yield();
    } else if (ms == 0) std::this_thread::yield();
    else std::this_thread::sleep_for(std::chrono::milliseconds(ms));
    ret_stdcall(ctx, 1, 0);
}

// ============================================================================
// Public Helpers
// ============================================================================

std::string read_cstr(uint8_t* base, uint32_t va, size_t max_len) {
    if (!base || !va) return {};
    const char* p = reinterpret_cast<const char*>(base + va);
    size_t n = 0;
    while (n < max_len && p[n] != '\0') ++n;
    return std::string(p, n);
}

std::string read_wstr(uint8_t* base, uint32_t va, size_t max_chars) {
    if (!base || !va) return {};
    std::string out;
    for (size_t i = 0; i < max_chars; ++i) {
        uint16_t ch = rd16(base, va + static_cast<uint32_t>(i) * 2u);
        if (ch == 0) break;
        if (ch < 0x80) {
            out.push_back(static_cast<char>(ch));
        } else if (ch < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (ch >> 6)));
            out.push_back(static_cast<char>(0x80 | (ch & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xE0 | (ch >> 12)));
            out.push_back(static_cast<char>(0x80 | ((ch >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (ch & 0x3F)));
        }
    }
    return out;
}

uint32_t write_cstr(uint8_t* base, uint32_t va, uint32_t cap, const std::string& s) {
    if (!base || !va || cap == 0) return 0;
    uint32_t n = std::min<uint32_t>(static_cast<uint32_t>(s.size()), cap - 1);
    std::memcpy(base + va, s.data(), n);
    base[va + n] = '\0';
    return n;
}

uint32_t write_wstr(uint8_t* base, uint32_t va, uint32_t cap_wchars, const std::string& s) {
    if (!base || !va || cap_wchars == 0) return 0;
    uint32_t n = std::min<uint32_t>(static_cast<uint32_t>(s.size()), cap_wchars - 1);
    for (uint32_t i = 0; i < n; ++i) {
        wr16(base, va + i * 2u, static_cast<uint8_t>(s[i]));
    }
    wr16(base, va + n * 2u, 0);
    return n;
}

void set_game_root_dir(const std::string& dir) { g_game_root_dir = dir; }
const std::string& get_game_root_dir() { return g_game_root_dir; }
std::string save_copies_dir() { return g_game_root_dir + "/saves_copias"; }
std::string save_dir() { return g_game_root_dir + "/saves/NBGI/DarkSouls"; }

// O jogo pede "DRAKS0005.sl2" sem pasta, e o arquivo ia parar ao lado do executavel, onde o launcher e a nuvem nao olham.
// Enquanto existir um save antigo la (a mudanca e do launcher, PcSaves.kt), continua a valer o antigo.
std::filesystem::path redirect_save(const std::filesystem::path& p) {
    std::string ext = p.extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    std::error_code ec;
    const fs::path root(g_game_root_dir);
    if (ext != ".sl2" || p.lexically_normal().parent_path() != root.lexically_normal() || fs::exists(root / "DRAKS0005.sl2", ec)) return p;
    return fs::path(save_dir()) / p.filename();
}

static std::string map_game_path(const std::string& win_path);
std::string resolve_game_path(const std::string& win_path) { return redirect_save(map_game_path(win_path)).string(); }

static std::string map_game_path(const std::string& win_path) {
    std::string p = win_path;
    std::replace(p.begin(), p.end(), '\\', '/');
    // Caminho do host ja resolvido (ex.: devolvido por outra API): nao prefixar a raiz de novo.
    if (!g_game_root_dir.empty() && g_game_root_dir != "." && p.rfind(g_game_root_dir + "/", 0) == 0) return p;
    if (p.size() >= 2 && p[1] == ':') p = p.substr(2);
    while (!p.empty() && p[0] == '/') p.erase(p.begin());
    if (p.rfind("./", 0) == 0) p = p.substr(2);
    if (p.empty()) return g_game_root_dir;
    std::string full = g_game_root_dir + "/" + p;
    if (fs::exists(full)) return full;
    // Busca case-insensitive simples no diretorio raiz
    std::string lower_p = p;
    std::transform(lower_p.begin(), lower_p.end(), lower_p.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    std::error_code ec;
    for (const auto& entry : fs::directory_iterator(g_game_root_dir, ec)) {
        std::string fn = entry.path().filename().string();
        std::string lfn = fn;
        std::transform(lfn.begin(), lfn.end(), lfn.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        if (lfn == lower_p) return entry.path().string();
    }
    return full;
}

uint32_t alloc_com_vtable(uint8_t* base, uint32_t num_methods, ComHandlerFn handler, uint32_t base_method_id) {
    std::lock_guard<std::mutex> lk(g_com_mtx);
    uint32_t vt_va = alloc_guest_buf(num_methods * 4u);
    for (uint32_t i = 0; i < num_methods; ++i) {
        uint32_t id = static_cast<uint32_t>(g_com_thunks.size());
        g_com_thunks.push_back({handler, base_method_id + i});
        wr32(base, vt_va + i * 4u, 0x7E000000u + id * 4u);
    }
    return vt_va;
}

uint32_t alloc_com_object(uint8_t* base, uint32_t vtable_va, uint32_t extra_bytes) {
    uint32_t obj_va = alloc_guest_buf(4u + extra_bytes);
    std::memset(base + obj_va, 0, 4u + extra_bytes);
    wr32(base, obj_va, vtable_va);
    return obj_va;
}

bool dispatch_com_thunk(X86Context& ctx, uint8_t* base, uint32_t target_va) {
    if ((target_va & 0xFF000000u) != 0x7E000000u) return false;
    uint32_t id = (target_va - 0x7E000000u) >> 2;
    ComThunkEntry entry{};
    {
        std::lock_guard<std::mutex> lk(g_com_mtx);
        if (id >= g_com_thunks.size()) return false;
        entry = g_com_thunks[id];
    }
    if (!entry.handler) return false;
    entry.handler(ctx, base, entry.method_id);
    return true;
}

Ds1GraphicsConfig& graphics_config() { return g_gfx_cfg; }

void load_graphics_config_from_ini(const std::string& ini_path) {
    std::ifstream f(ini_path);
    if (!f) return;
    std::string line;
    std::string sec;
    bool has_window_size = false;
    while (std::getline(f, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.size() >= 2 && line.front() == '[' && line.back() == ']') {
            sec = line.substr(1, line.size() - 2);
            continue;
        }
        auto eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string k = line.substr(0, eq);
        int v = std::atoi(line.substr(eq + 1).c_str());
        if (k == "Width" && v >= 320) {
            if (sec == "DisplaySettingWindow" || (!has_window_size && sec != "DisplaySettingFullScreen")) {
                g_gfx_cfg.width = v;
                if (sec == "DisplaySettingWindow") has_window_size = true;
            }
        } else if (k == "Height" && v >= 240) {
            if (sec == "DisplaySettingWindow" || (!has_window_size && sec != "DisplaySettingFullScreen")) {
                g_gfx_cfg.height = v;
                if (sec == "DisplaySettingWindow") has_window_size = true;
            }
        } else if (k == "Fullscreen") g_gfx_cfg.fullscreen = (v != 0);
        else if (k == "Antialiasing") g_gfx_cfg.antialiasing = (v != 0);
        else if (k == "Blur") g_gfx_cfg.motion_blur = (v != 0);
        else if (k == "RefreshRate" && v >= 30) g_gfx_cfg.refresh_rate = v;
    }
}

namespace {
struct IniSection {
    std::string name;
    std::vector<std::string> lines;  // linhas cruas (inclui comentarios/linhas vazias)
};

std::vector<IniSection> ini_parse(const std::string& path) {
    std::vector<IniSection> out(1);  // secao 0: linhas antes do primeiro [cabecalho]
    std::ifstream f(path);
    std::string line;
    while (f && std::getline(f, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.size() >= 2 && line.front() == '[' && line.back() == ']') {
            out.push_back({line.substr(1, line.size() - 2), {}});
        } else {
            out.back().lines.push_back(line);
        }
    }
    return out;
}

bool ieq(const std::string& a, const std::string& b) {
    return a.size() == b.size() && std::equal(a.begin(), a.end(), b.begin(), [](char x, char y) {
        return std::tolower(static_cast<unsigned char>(x)) == std::tolower(static_cast<unsigned char>(y));
    });
}
} // namespace

bool ini_get_value(const std::string& ini_path, const std::string& section, const std::string& key,
                   std::string& out) {
    for (const auto& s : ini_parse(ini_path)) {
        if (!ieq(s.name, section)) continue;
        for (const auto& l : s.lines) {
            auto eq = l.find('=');
            if (eq != std::string::npos && ieq(l.substr(0, eq), key)) {
                out = l.substr(eq + 1);
                return true;
            }
        }
    }
    return false;
}

void ini_replace_section(const std::string& ini_path, const std::string& section,
                         const std::vector<std::pair<std::string, std::string>>& entries) {
    auto secs = ini_parse(ini_path);
    std::vector<std::string> body;
    for (const auto& [k, v] : entries) body.push_back(k + "=" + v);
    bool found = false;
    for (auto& s : secs) {
        if (!s.name.empty() && ieq(s.name, section)) {
            s.lines = body;
            found = true;
        }
    }
    if (!found) secs.push_back({section, body});
    const std::string tmp = ini_path + ".tmp";
    {
        std::ofstream f(tmp, std::ios::trunc);
        if (!f) return;
        for (size_t i = 0; i < secs.size(); ++i) {
            if (i > 0) f << "[" << secs[i].name << "]\r\n";
            for (const auto& l : secs[i].lines) f << l << "\r\n";
        }
    }
    std::rename(tmp.c_str(), ini_path.c_str());
}

void update_gamepad_state(uint16_t buttons, uint8_t lt, uint8_t rt, int16_t lx, int16_t ly, int16_t rx, int16_t ry) {
    g_pad.buttons.store(buttons, std::memory_order_relaxed);
    g_pad.lt.store(lt, std::memory_order_relaxed);
    g_pad.rt.store(rt, std::memory_order_relaxed);
    g_pad.lx.store(lx, std::memory_order_relaxed);
    g_pad.ly.store(ly, std::memory_order_relaxed);
    g_pad.rx.store(rx, std::memory_order_relaxed);
    g_pad.ry.store(ry, std::memory_order_relaxed);
    g_pad.packet.fetch_add(1, std::memory_order_relaxed);
}

void enqueue_win_char(uint16_t ch) {
    std::lock_guard<std::mutex> lk(g_msg_mtx);
    uint64_t until = now_ms_monotonic() + 120u;
    if (ch == 0x1Bu) {
        g_vk_down_until_ms[0x1B].store(until, std::memory_order_relaxed);
        g_msg_queue.push_back({0x0100u, 0x1Bu, 0x00010001u}); // WM_KEYDOWN VK_ESCAPE
        g_msg_queue.push_back({0x0101u, 0x1Bu, 0xC0010001u}); // WM_KEYUP VK_ESCAPE
    } else if (ch == '\r' || ch == '\n') {
        g_vk_down_until_ms[0x0D].store(until, std::memory_order_relaxed);
        g_msg_queue.push_back({0x0100u, 0x0Du, 0x001C0001u}); // WM_KEYDOWN VK_RETURN
        g_msg_queue.push_back({0x0102u, 0x0Du, 0x001C0001u}); // WM_CHAR '\r'
        g_msg_queue.push_back({0x0101u, 0x0Du, 0xC01C0001u}); // WM_KEYUP VK_RETURN
    } else if (ch == '\b') {
        g_vk_down_until_ms[0x08].store(until, std::memory_order_relaxed);
        g_msg_queue.push_back({0x0100u, 0x08u, 0x000E0001u}); // WM_KEYDOWN VK_BACK
        g_msg_queue.push_back({0x0102u, 0x08u, 0x000E0001u}); // WM_CHAR '\b'
        g_msg_queue.push_back({0x0101u, 0x08u, 0xC00E0001u}); // WM_KEYUP VK_BACK
    } else if (ch >= 0x20u) {
        uint8_t vk = 0;
        if (ch < 128) {
            vk = static_cast<uint8_t>(std::toupper(static_cast<unsigned char>(ch)));
            g_vk_down_until_ms[vk].store(until, std::memory_order_relaxed);
        }
        if (vk != 0) g_msg_queue.push_back({0x0100u, vk, 1u}); // WM_KEYDOWN
        g_msg_queue.push_back({0x0102u, static_cast<uint32_t>(ch), 1u}); // WM_CHAR
        if (vk != 0) g_msg_queue.push_back({0x0101u, vk, 0xC0000001u}); // WM_KEYUP
    }
}

void register_ds1_win32_apis() {
    auto& rt = dfd::rt::Runtime::instance();
    rt.set_com_dispatch_handler(dispatch_com_thunk);

    // KERNEL32
    rt.register_api("kernel32.dll", "GetCommandLineA", k32_GetCommandLineA);
    rt.register_api("kernel32.dll", "GetCommandLineW", k32_GetCommandLineW);
    rt.register_api("kernel32.dll", "GetEnvironmentStrings", k32_GetEnvironmentStrings);
    rt.register_api("kernel32.dll", "GetEnvironmentStringsW", k32_GetEnvironmentStringsW);
    rt.register_api("kernel32.dll", "FreeEnvironmentStringsA", k32_FreeEnvironmentStringsA);
    rt.register_api("kernel32.dll", "FreeEnvironmentStringsW", k32_FreeEnvironmentStringsW);
    rt.register_api("kernel32.dll", "SetEnvironmentVariableA", k32_SetEnvironmentVariableA);
    rt.register_api("kernel32.dll", "GetStartupInfoA", k32_GetStartupInfoA);
    rt.register_api("kernel32.dll", "GetModuleHandleA", k32_GetModuleHandleA);
    rt.register_api("kernel32.dll", "GetModuleHandleW", k32_GetModuleHandleW);
    rt.register_api("kernel32.dll", "GetModuleFileNameA", k32_GetModuleFileNameA);
    rt.register_api("kernel32.dll", "GetModuleFileNameW", k32_GetModuleFileNameW);
    rt.register_api("kernel32.dll", "LoadLibraryA", k32_LoadLibraryA);
    rt.register_api("kernel32.dll", "LoadLibraryW", k32_LoadLibraryW);
    rt.register_api("kernel32.dll", "FreeLibrary", k32_FreeLibrary);
    rt.register_api("kernel32.dll", "GetProcAddress", k32_GetProcAddress);
    rt.register_api("kernel32.dll", "GetSystemInfo", k32_GetSystemInfo);
    rt.register_api("kernel32.dll", "VirtualQuery", k32_VirtualQuery);
    rt.register_api("kernel32.dll", "InterlockedIncrement", k32_InterlockedIncrement);
    rt.register_api("kernel32.dll", "InterlockedDecrement", k32_InterlockedDecrement);
    rt.register_api("kernel32.dll", "InterlockedExchange", k32_InterlockedExchange);
    rt.register_api("kernel32.dll", "InterlockedExchangeAdd", k32_InterlockedExchangeAdd);
    rt.register_api("kernel32.dll", "InterlockedCompareExchange", k32_InterlockedCompareExchange);
    rt.register_api("kernel32.dll", "GetACP", k32_GetACP);
    rt.register_api("kernel32.dll", "GetOEMCP", k32_GetOEMCP);
    rt.register_api("kernel32.dll", "GetConsoleCP", k32_GetConsoleCP);
    rt.register_api("kernel32.dll", "GetConsoleOutputCP", k32_GetConsoleOutputCP);
    rt.register_api("kernel32.dll", "IsValidCodePage", k32_IsValidCodePage);
    rt.register_api("kernel32.dll", "IsValidLocale", k32_IsValidLocale);
    rt.register_api("kernel32.dll", "GetUserDefaultLCID", k32_GetUserDefaultLCID);
    rt.register_api("kernel32.dll", "GetSystemDefaultLCID", k32_GetSystemDefaultLCID);
    rt.register_api("kernel32.dll", "GetUserDefaultLangID", k32_GetUserDefaultLangID);
    rt.register_api("kernel32.dll", "GetSystemDefaultLangID", k32_GetSystemDefaultLangID);
    rt.register_api("kernel32.dll", "GetCPInfo", k32_GetCPInfo);
    rt.register_api("kernel32.dll", "MultiByteToWideChar", k32_MultiByteToWideChar);
    rt.register_api("kernel32.dll", "WideCharToMultiByte", k32_WideCharToMultiByte);
    rt.register_api("kernel32.dll", "GetStringTypeW", k32_GetStringTypeW);
    rt.register_api("kernel32.dll", "GetStringTypeA", k32_GetStringTypeA);
    rt.register_api("kernel32.dll", "LCMapStringW", k32_LCMapStringW);
    rt.register_api("kernel32.dll", "LCMapStringA", k32_LCMapStringA);
    rt.register_api("kernel32.dll", "CompareStringW", k32_CompareStringW);
    rt.register_api("kernel32.dll", "CompareStringA", k32_CompareStringA);
    rt.register_api("kernel32.dll", "lstrcmpW", k32_lstrcmpW);
    rt.register_api("kernel32.dll", "GetSystemTimeAsFileTime", k32_GetSystemTimeAsFileTime);
    rt.register_api("kernel32.dll", "GetLocalTime", k32_GetLocalTime);
    rt.register_api("kernel32.dll", "FileTimeToSystemTime", k32_FileTimeToSystemTime);
    rt.register_api("kernel32.dll", "SystemTimeToFileTime", k32_SystemTimeToFileTime);
    rt.register_api("kernel32.dll", "FileTimeToLocalFileTime", k32_FileTimeToLocalFileTime);
    rt.register_api("kernel32.dll", "LocalFileTimeToFileTime", k32_LocalFileTimeToFileTime);
    rt.register_api("kernel32.dll", "GetTimeZoneInformation", k32_GetTimeZoneInformation);
    rt.register_api("kernel32.dll", "GetFileAttributesA", k32_GetFileAttributesA);
    rt.register_api("kernel32.dll", "GetFileAttributesW", k32_GetFileAttributesW);
    rt.register_api("kernel32.dll", "GetFileType", k32_GetFileType);
    rt.register_api("kernel32.dll", "FlushFileBuffers", k32_FlushFileBuffers);
    rt.register_api("kernel32.dll", "CloseHandle", k32_CloseHandle);
    rt.register_api("kernel32.dll", "SetEndOfFile", k32_SetEndOfFile);
    rt.register_api("kernel32.dll", "GetOverlappedResult", k32_GetOverlappedResult);
    rt.register_api("kernel32.dll", "GetFileInformationByHandle", k32_GetFileInformationByHandle);
    rt.register_api("kernel32.dll", "CreateDirectoryW", k32_CreateDirectoryW);
    rt.register_api("kernel32.dll", "DeleteFileA", k32_DeleteFileA);
    rt.register_api("kernel32.dll", "DeleteFileW", k32_DeleteFileW);
    rt.register_api("kernel32.dll", "RemoveDirectoryW", k32_RemoveDirectoryW);
    rt.register_api("kernel32.dll", "MoveFileA", k32_MoveFileA);
    rt.register_api("kernel32.dll", "MoveFileW", k32_MoveFileW);
    rt.register_api("kernel32.dll", "GetFullPathNameA", k32_GetFullPathNameA);
    rt.register_api("kernel32.dll", "GetFullPathNameW", k32_GetFullPathNameW);
    rt.register_api("kernel32.dll", "GetTempPathW", k32_GetTempPathW);
    rt.register_api("kernel32.dll", "GetTempFileNameW", k32_GetTempFileNameW);
    rt.register_api("kernel32.dll", "GetDriveTypeW", k32_GetDriveTypeW);
    rt.register_api("kernel32.dll", "GetDiskFreeSpaceW", k32_GetDiskFreeSpaceW);
    rt.register_api("kernel32.dll", "GetDiskFreeSpaceExW", k32_GetDiskFreeSpaceExW);
    rt.register_api("kernel32.dll", "FindFirstFileA", k32_FindFirstFileA);
    rt.register_api("kernel32.dll", "FindNextFileA", k32_FindNextFileA);
    rt.register_api("kernel32.dll", "FindFirstFileW", k32_FindFirstFileW);
    rt.register_api("kernel32.dll", "FindNextFileW", k32_FindNextFileW);
    rt.register_api("kernel32.dll", "FindClose", k32_FindClose);
    rt.register_api("kernel32.dll", "GetPrivateProfileIntW", k32_GetPrivateProfileIntW);
    rt.register_api("kernel32.dll", "WritePrivateProfileSectionW", k32_WritePrivateProfileSectionW);
    rt.register_api("kernel32.dll", "CreateEventW", k32_CreateEventW);
    rt.register_api("kernel32.dll", "CreateMutexW", k32_CreateMutexW);
    rt.register_api("kernel32.dll", "CreateSemaphoreW", k32_CreateSemaphoreW);
    rt.register_api("kernel32.dll", "OutputDebugStringA", k32_OutputDebugStringA_ds1);
    rt.register_api("kernel32.dll", "OutputDebugStringW", k32_OutputDebugStringW);
    rt.register_api("kernel32.dll", "MulDiv", k32_MulDiv);
    rt.register_api("kernel32.dll", "SetHandleCount", stdcall_stub<1, 32>);
    rt.register_api("kernel32.dll", "SetStdHandle", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "GetConsoleMode", stdcall_stub<2, 0>);
    rt.register_api("kernel32.dll", "WriteConsoleA", stdcall_stub<5, 1>);
    rt.register_api("kernel32.dll", "WriteConsoleW", stdcall_stub<5, 1>);
    rt.register_api("kernel32.dll", "GetLocaleInfoA", stdcall_stub<4, 0>);
    rt.register_api("kernel32.dll", "GetLocaleInfoW", stdcall_stub<4, 0>);
    rt.register_api("kernel32.dll", "EnumSystemLocalesA", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "GetDateFormatA", stdcall_stub<6, 0>);
    rt.register_api("kernel32.dll", "GetTimeFormatA", stdcall_stub<6, 0>);
    rt.register_api("kernel32.dll", "GetSystemDirectoryA", stdcall_stub<2, 0>);
    rt.register_api("kernel32.dll", "SetUnhandledExceptionFilter", stdcall_stub<1, 0>);
    rt.register_api("kernel32.dll", "UnhandledExceptionFilter", stdcall_stub<1, 0>);
    rt.register_api("kernel32.dll", "TerminateProcess", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "GetExitCodeProcess", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "CreateProcessA", stdcall_stub<10, 0>);
    rt.register_api("kernel32.dll", "RtlUnwind", stdcall_stub<4, 0>);
    rt.register_api("kernel32.dll", "RaiseException", stdcall_stub<4, 0>);
    rt.register_api("kernel32.dll", "DebugBreak", stdcall_stub<0, 0>);
    rt.register_api("kernel32.dll", "SetErrorMode", stdcall_stub<1, 0>);
    rt.register_api("kernel32.dll", "FormatMessageW", stdcall_stub<7, 0>);
    rt.register_api("kernel32.dll", "ExitThread", [](X86Context& c, uint8_t* b) {
        throw dfd::rt::GuestThreadExit{arg(c, b, 0)};
    });
    rt.register_api("kernel32.dll", "GetExitCodeThread", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "SetThreadIdealProcessor", stdcall_stub<2, 0>);
    rt.register_api("kernel32.dll", "GetThreadPriority", stdcall_stub<1, 0>);
    rt.register_api("kernel32.dll", "SetThreadPriority", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "ResumeThread", k32_ResumeThread);
    rt.register_api("kernel32.dll", "SuspendThread", stdcall_stub<1, 0>);
    rt.register_api("kernel32.dll", "TerminateThread", stdcall_stub<2, 1>);
    rt.register_api("kernel32.dll", "Sleep", ds1_k32_Sleep);
    rt.register_api("kernel32.dll", "QueryPerformanceCounter", ds1_k32_QueryPerformanceCounter);
    rt.register_api("xinput1_3.dll", "XInputGetState", ds1_xinput_GetState);
    rt.register_api_ordinal("xinput1_3.dll", 2, ds1_xinput_GetState);

    // USER32 (36 imports)
    rt.register_api("user32.dll", "CreateWindowExW", u32_CreateWindowExW);
    rt.register_api("user32.dll", "RegisterClassExW", u32_RegisterClassExW);
    rt.register_api("user32.dll", "GetDesktopWindow", u32_GetDesktopWindow);
    rt.register_api("user32.dll", "GetForegroundWindow", u32_GetForegroundWindow);
    rt.register_api("user32.dll", "GetClientRect", u32_GetClientRect);
    rt.register_api("user32.dll", "GetWindowRect", u32_GetWindowRect);
    rt.register_api("user32.dll", "PeekMessageW", u32_PeekMessageW);
    rt.register_api("user32.dll", "GetMessageW", u32_GetMessageW);
    rt.register_api("user32.dll", "MessageBoxW", u32_MessageBoxW);
    rt.register_api("user32.dll", "wsprintfW", u32_wsprintfW);
    rt.register_api("user32.dll", "RegisterWindowMessageW", stdcall_stub<1, 0xC100>);
    rt.register_api("user32.dll", "MsgWaitForMultipleObjects", stdcall_stub<5, 0x102>); // WAIT_TIMEOUT
    rt.register_api("user32.dll", "GetQueueStatus", stdcall_stub<1, 0>);
    rt.register_api("user32.dll", "PostThreadMessageW", stdcall_stub<4, 1>);
    rt.register_api("user32.dll", "GetAsyncKeyState", u32_GetAsyncKeyState);
    rt.register_api("user32.dll", "GetKeyboardState", u32_GetKeyboardState);
    rt.register_api("user32.dll", "GetKeyState", u32_GetKeyState);
    rt.register_api("user32.dll", "PostMessageW", stdcall_stub<4, 1>);
    rt.register_api("user32.dll", "InvalidateRect", stdcall_stub<3, 1>);
    rt.register_api("user32.dll", "SetWindowPos", stdcall_stub<7, 1>);
    rt.register_api("user32.dll", "MoveWindow", stdcall_stub<6, 1>);
    rt.register_api("user32.dll", "SetWindowLongW", stdcall_stub<3, 0>);
    rt.register_api("user32.dll", "AdjustWindowRect", stdcall_stub<3, 1>);
    rt.register_api("user32.dll", "DispatchMessageW", u32_DispatchMessageW);
    rt.register_api("user32.dll", "TranslateMessage", stdcall_stub<1, 0>);
    rt.register_api("user32.dll", "UpdateWindow", stdcall_stub<1, 1>);
    rt.register_api("user32.dll", "ShowWindow", stdcall_stub<2, 1>);
    rt.register_api("user32.dll", "LoadCursorW", stdcall_stub<2, 1>);
    rt.register_api("user32.dll", "LoadIconW", stdcall_stub<2, 1>);
    rt.register_api("user32.dll", "DefWindowProcW", stdcall_stub<4, 0>);
    rt.register_api("user32.dll", "SendInput", stdcall_stub<3, 0>);
    rt.register_api("user32.dll", "GetMessageExtraInfo", stdcall_stub<0, 0>);
    rt.register_api("user32.dll", "SetTimer", stdcall_stub<4, 1>);
    rt.register_api("user32.dll", "ScreenToClient", stdcall_stub<2, 1>);
    rt.register_api("user32.dll", "ClientToScreen", stdcall_stub<2, 1>);
    rt.register_api("user32.dll", "GetCursorPos", stdcall_stub<1, 1>);
    rt.register_api("user32.dll", "PostQuitMessage", u32_PostQuitMessage);

    // ADVAPI32 / SHELL32 / OLE32 / OLEAUT32 / WINMM / DINPUT8
    rt.register_api("advapi32.dll", "GetUserNameW", advapi_GetUserNameW);
    rt.register_api("shell32.dll", "SHGetFolderPathW", shell32_SHGetFolderPathW);
    rt.register_api("shell32.dll", "CommandLineToArgvW", shell32_CommandLineToArgvW);
    rt.register_api("ole32.dll", "CoInitialize", stdcall_stub<1, 0>);
    rt.register_api("ole32.dll", "CoInitializeEx", stdcall_stub<2, 0>);
    rt.register_api("ole32.dll", "CoUninitialize", stdcall_stub<0, 0>);
    rt.register_api("ole32.dll", "CoFreeUnusedLibraries", stdcall_stub<0, 0>);
    rt.register_api("ole32.dll", "CoTaskMemAlloc", ole32_CoTaskMemAlloc);
    rt.register_api("ole32.dll", "CoTaskMemFree", ole32_CoTaskMemFree);
    rt.register_api("ole32.dll", "CoCreateInstance", stdcall_stub<5, 0x80004002u>); // E_NOINTERFACE
    rt.register_api("ole32.dll", "CoSetProxyBlanket", stdcall_stub<8, 0>);
    rt.register_api_ordinal("oleaut32.dll", 2, stdcall_stub<1, 0>); // SysAllocString
    rt.register_api_ordinal("oleaut32.dll", 6, stdcall_stub<1, 0>); // SysFreeString
    rt.register_api("winmm.dll", "timeSetEvent", stdcall_stub<5, 1>);
    rt.register_api("winmm.dll", "timeKillEvent", stdcall_stub<1, 0>);
    rt.register_api("dinput8.dll", "DirectInput8Create", dinput8_Create);

    // WS2_32 (offline stubs: WSAStartup=0, demais retornam erro offline)
    rt.register_api_ordinal("ws2_32.dll", 115, stdcall_stub<2, 0>);          // WSAStartup -> 0
    rt.register_api_ordinal("ws2_32.dll", 116, stdcall_stub<0, 0>);          // WSACleanup -> 0
    rt.register_api_ordinal("ws2_32.dll", 111, stdcall_stub<0, 10051>);      // WSAGetLastError -> WSAENETUNREACH
    rt.register_api_ordinal("ws2_32.dll", 112, stdcall_stub<1, 0>);          // WSASetLastError
    rt.register_api_ordinal("ws2_32.dll", 23, stdcall_stub<3, 0xFFFFFFFFu>); // socket -> INVALID_SOCKET
    rt.register_api_ordinal("ws2_32.dll", 3, stdcall_stub<1, 0>);            // closesocket
    rt.register_api_ordinal("ws2_32.dll", 2, stdcall_stub<3, 0xFFFFFFFFu>);  // bind
    rt.register_api_ordinal("ws2_32.dll", 4, stdcall_stub<3, 0xFFFFFFFFu>);  // connect
    rt.register_api_ordinal("ws2_32.dll", 13, stdcall_stub<3, 0xFFFFFFFFu>); // listen
    rt.register_api_ordinal("ws2_32.dll", 1, stdcall_stub<3, 0xFFFFFFFFu>);  // accept
    rt.register_api_ordinal("ws2_32.dll", 16, stdcall_stub<4, 0xFFFFFFFFu>); // recv
    rt.register_api_ordinal("ws2_32.dll", 17, stdcall_stub<6, 0xFFFFFFFFu>); // recvfrom
    rt.register_api_ordinal("ws2_32.dll", 19, stdcall_stub<4, 0xFFFFFFFFu>); // send
    rt.register_api_ordinal("ws2_32.dll", 20, stdcall_stub<6, 0xFFFFFFFFu>); // sendto
    rt.register_api_ordinal("ws2_32.dll", 18, stdcall_stub<5, 0>);           // select
    rt.register_api_ordinal("ws2_32.dll", 11, stdcall_stub<1, 0x0100007Fu>); // inet_addr
    rt.register_api_ordinal("ws2_32.dll", 12, ws2_inet_ntoa);                // inet_ntoa
    rt.register_api_ordinal("ws2_32.dll", 21, stdcall_stub<5, 0>);           // setsockopt
    rt.register_api_ordinal("ws2_32.dll", 7, stdcall_stub<5, 0>);            // getsockopt
    rt.register_api_ordinal("ws2_32.dll", 6, stdcall_stub<3, 0>);            // getsockname
    rt.register_api_ordinal("ws2_32.dll", 5, stdcall_stub<3, 0>);            // getpeername
    rt.register_api_ordinal("ws2_32.dll", 22, stdcall_stub<2, 0>);           // shutdown
    rt.register_api_ordinal("ws2_32.dll", 8, stdcall_stub<1, 0>);            // htonl
    rt.register_api_ordinal("ws2_32.dll", 9, stdcall_stub<1, 0>);            // htons
    rt.register_api_ordinal("ws2_32.dll", 14, stdcall_stub<1, 0>);           // ntohl
    rt.register_api_ordinal("ws2_32.dll", 15, stdcall_stub<1, 0>);           // ntohs
    rt.register_api_ordinal("ws2_32.dll", 10, stdcall_stub<1, 0xFFFFFFFFu>); // inet_addr
    rt.register_api_ordinal("ws2_32.dll", 11, stdcall_stub<1, 0>);           // inet_ntoa
    rt.register_api_ordinal("ws2_32.dll", 51, stdcall_stub<3, 0>);           // gethostbyaddr
    rt.register_api_ordinal("ws2_32.dll", 52, stdcall_stub<1, 0>);           // gethostbyname
    rt.register_api_ordinal("ws2_32.dll", 55, stdcall_stub<2, 0>);           // getservbyname
    rt.register_api_ordinal("ws2_32.dll", 56, stdcall_stub<2, 0>);           // getservbyport
    rt.register_api_ordinal("ws2_32.dll", 57, stdcall_stub<2, 0>);           // gethostname
    rt.register_api_ordinal("ws2_32.dll", 101, stdcall_stub<3, 0>);          // WSAAsyncSelect
    rt.register_api_ordinal("ws2_32.dll", 151, stdcall_stub<2, 0>);          // __WSAFDIsSet
    rt.register_api("ws2_32.dll", "WSACreateEvent", stdcall_stub<0, 1>);
    rt.register_api("ws2_32.dll", "WSACloseEvent", stdcall_stub<1, 1>);
    rt.register_api("ws2_32.dll", "WSASetEvent", stdcall_stub<1, 1>);
    rt.register_api("ws2_32.dll", "WSAEventSelect", stdcall_stub<3, 0>);
    rt.register_api("ws2_32.dll", "WSAEnumNetworkEvents", stdcall_stub<3, 0>);
    rt.register_api("ws2_32.dll", "WSAWaitForMultipleEvents", stdcall_stub<5, 0x102>);
}

} // namespace ds1
