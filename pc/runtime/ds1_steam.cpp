// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "ds1_runtime.hpp"

#include <cstdio>

namespace ds1 {

namespace {

// Interfaces Steam offline na memoria guest (vtable com 64 slots cada)
uint32_t g_steam_user_obj = 0;
uint32_t g_steam_stats_obj = 0;
uint32_t g_steam_utils_obj = 0;
uint32_t g_steam_friends_obj = 0;
uint32_t g_steam_matchmaking_obj = 0;
uint32_t g_steam_remote_storage_obj = 0;
uint32_t g_steam_client_obj = 0;
uint32_t g_steam_networking_obj = 0;

void steam_iface_stub(X86Context& ctx, uint8_t* base, uint32_t method_id) {
    const uint32_t iface = method_id >> 8;
    const uint32_t slot  = method_id & 0xFFu;
    // ISteamUser (iface=0):
    //   slot 1 = BLoggedOn() -> 0 (offline mode limpo)
    //   slot 2 = GetSteamID(CSteamID* out) -> retorna SteamID valido offline
    if (iface == 0) {
        if (slot == 1) { ret_thiscall(ctx, 0, 0); return; }
        if (slot == 2) {
            uint32_t p = arg(ctx, base, 0);
            if (p >= 0x00100000u && p < 0x70000000u) {
                wr64(base, p, 0x0110000100001337ULL);
                ret_thiscall(ctx, 1, p);
                return;
            }
            ctx.edx = 0x01100001u;
            ret_thiscall(ctx, 0, 0x00001337u);
            return;
        }
    }
    // ISteamUserStats (iface=1): __thiscall arg counts
    if (iface == 1) {
        static const uint8_t kStatsArgs[24] = {
            0, 2, 2, 2, 2, 4, 2, 1, 1, 3, // 0..9
            0, 1, 2, 2, 2, 2, 1, 1, 0, 2, // 10..19
            1, 2, 1, 1                    // 20..23
        };
        uint32_t nargs = (slot < 24) ? kStatsArgs[slot] : 0;
        uint32_t rv = (slot == 0 || slot == 7 || slot == 10) ? 1u : 0u;
        ret_thiscall(ctx, nargs, rv);
        return;
    }
    // ISteamUtils (iface=2): GetAppID() -> 211420
    if (iface == 2) {
        static const uint8_t kUtilsArgs[24] = {
            0, 0, 0, 0, 0, 3, 3, 2, 0, 0, // 0..9 (9=GetAppID)
            1, 1, 2, 4, 0, 0, 0, 0, 0, 1, // 10..19
            0, 0, 1, 0                    // 20..23
        };
        uint32_t nargs = (slot < 24) ? kUtilsArgs[slot] : 0;
        ret_thiscall(ctx, nargs, (slot == 9) ? 211420u : 0u);
        return;
    }
    // ISteamFriends (iface=3): __thiscall arg counts
    if (iface == 3) {
        static const uint8_t kFrArgs[32] = {
            0, 1, 0, 1, 3, 2, 2, 2, 3, 2, // 0..9
            2, 2, 2, 2, 2, 3, 3, 3, 3, 3, // 10..19
            2, 2, 2, 2, 1, 2, 3, 3, 2, 2, // 20..29
            1, 1                          // 30..31
        };
        uint32_t nargs = (slot < 32) ? kFrArgs[slot] : 0;
        ret_thiscall(ctx, nargs, 0);
        return;
    }
    // ISteamRemoteStorage (iface=5): __thiscall arg counts
    if (iface == 5) {
        static const uint8_t kRsArgs[20] = {
            3, 3, 1, 1, 1, 2, 1, 1, 1, 1, // 0..9
            0, 2, 2, 0, 0, 1, 2, 1, 1, 1  // 10..19
        };
        uint32_t nargs = (slot < 20) ? kRsArgs[slot] : 0;
        ret_thiscall(ctx, nargs, 0);
        return;
    }
    // ISteamMatchmaking (iface=4): __thiscall arg counts (CSteamID = 2 dwords)
    if (iface == 4) {
        static const uint8_t kMmArgs[36] = {
            0, 6, 6, 5, 3, 3, 2, 1, 1, 1, // 0..9
            2, 1, 0, 2, 2, 2, 4, 3, 2, 3, // 10..19 (13=CreateLobby(2), 14=JoinLobby(2), 15=LeaveLobby(2))
            4, 3, 2, 5, 4, 3, 4, 2, 3, 2, // 20..29
            3, 3, 3, 3, 2, 2              // 30..35
        };
        uint32_t nargs = (slot < 36) ? kMmArgs[slot] : 0;
        ctx.edx = 0; // SteamAPICall_t 64-bit = 0 (falha/offline)
        ret_thiscall(ctx, nargs, 0);
        return;
    }
    // ISteamNetworking (iface=7): __thiscall arg counts
    if (iface == 7) {
        static const uint8_t kNetArgs[10] = { 6, 2, 5, 2, 2, 3, 3, 1, 2, 2 };
        uint32_t nargs = (slot < 10) ? kNetArgs[slot] : 0;
        ret_thiscall(ctx, nargs, 0);
        return;
    }
    ret_thiscall(ctx, 0, 0);
}

void ensure_steam_objects(uint8_t* base) {
    if (g_steam_user_obj) return;
    auto mk = [&](uint32_t iface_id) {
        uint32_t vt = alloc_com_vtable(base, 64, steam_iface_stub, iface_id << 8);
        return alloc_com_object(base, vt, 16);
    };
    g_steam_user_obj           = mk(0);
    g_steam_stats_obj          = mk(1);
    g_steam_utils_obj          = mk(2);
    g_steam_friends_obj        = mk(3);
    g_steam_matchmaking_obj    = mk(4);
    g_steam_remote_storage_obj = mk(5);
    g_steam_client_obj         = mk(6);
    g_steam_networking_obj     = mk(7);
}

void steam_Init(X86Context& ctx, uint8_t* base) {
    ensure_steam_objects(base);
    std::fprintf(stderr, "[DS1-STEAM] SteamAPI_Init() -> 1 (offline)\n");
    ret_cdecl(ctx, 1);
}
void steam_RestartAppIfNecessary(X86Context& ctx, uint8_t*) { ret_cdecl(ctx, 0); }
void steam_RunCallbacks(X86Context& ctx, uint8_t*) {
    ret_cdecl(ctx, 0);
}
void steam_RegisterCallback(X86Context& ctx, uint8_t*) { ret_cdecl(ctx, 0); }
void steam_UnregisterCallback(X86Context& ctx, uint8_t*) { ret_cdecl(ctx, 0); }
void steam_RegisterCallResult(X86Context& ctx, uint8_t*) { ret_cdecl(ctx, 0); }
void steam_UnregisterCallResult(X86Context& ctx, uint8_t*) { ret_cdecl(ctx, 0); }

void steam_User(X86Context& ctx, uint8_t* base)          { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_user_obj); }
void steam_UserStats(X86Context& ctx, uint8_t* base)     { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_stats_obj); }
void steam_Utils(X86Context& ctx, uint8_t* base)         { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_utils_obj); }
void steam_Friends(X86Context& ctx, uint8_t* base)       { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_friends_obj); }
void steam_Matchmaking(X86Context& ctx, uint8_t* base)   { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_matchmaking_obj); }
void steam_RemoteStorage(X86Context& ctx, uint8_t* base) { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_remote_storage_obj); }
void steam_Client(X86Context& ctx, uint8_t* base)        { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_client_obj); }
void steam_Networking(X86Context& ctx, uint8_t* base)    { ensure_steam_objects(base); ret_cdecl(ctx, g_steam_networking_obj); }

} // namespace

void register_ds1_steam_apis() {
    auto& rt = dfd::rt::Runtime::instance();
    rt.register_api("steam_api.dll", "SteamAPI_Init", steam_Init);
    rt.register_api("steam_api.dll", "SteamAPI_RestartAppIfNecessary", steam_RestartAppIfNecessary);
    rt.register_api("steam_api.dll", "SteamAPI_RunCallbacks", steam_RunCallbacks);
    rt.register_api("steam_api.dll", "SteamAPI_RegisterCallback", steam_RegisterCallback);
    rt.register_api("steam_api.dll", "SteamAPI_UnregisterCallback", steam_UnregisterCallback);
    rt.register_api("steam_api.dll", "SteamAPI_RegisterCallResult", steam_RegisterCallResult);
    rt.register_api("steam_api.dll", "SteamAPI_UnregisterCallResult", steam_UnregisterCallResult);
    rt.register_api("steam_api.dll", "SteamUser", steam_User);
    rt.register_api("steam_api.dll", "SteamUserStats", steam_UserStats);
    rt.register_api("steam_api.dll", "SteamUtils", steam_Utils);
    rt.register_api("steam_api.dll", "SteamFriends", steam_Friends);
    rt.register_api("steam_api.dll", "SteamMatchmaking", steam_Matchmaking);
    rt.register_api("steam_api.dll", "SteamRemoteStorage", steam_RemoteStorage);
    rt.register_api("steam_api.dll", "SteamClient", steam_Client);
    rt.register_api("steam_api.dll", "SteamNetworking", steam_Networking);
}

} // namespace ds1

extern "C" {
void __imp__sub_00559E60(dfd::rt::X86Context& ctx, uint8_t* base);
void __imp__sub_00F81C60(dfd::rt::X86Context& ctx, uint8_t* base);
void __imp__sub_00F95410(dfd::rt::X86Context& ctx, uint8_t* base);

void sub_00559E60(dfd::rt::X86Context& ctx, uint8_t* base) {
    static int c = 0;
    if (++c <= 20) {
        uint32_t f = ds1::rd32(base, ctx.esp + 4u);
        uint32_t l = ds1::rd32(base, ctx.esp + 8u);
        uint32_t m = ds1::rd32(base, ctx.esp + 12u);
        const char* fs = (f >= 0x00400000u && f < 0x70000000u) ? reinterpret_cast<const char*>(base + f) : "?";
        const char* ms = (m >= 0x00400000u && m < 0x70000000u) ? reinterpret_cast<const char*>(base + m) : "?";
        std::fprintf(stderr, "[DL-ASSERT #%d] tid=%u %s:%u msg=%s\n", c, dfd::rt::KernelState::current_thread_id(), fs, l, ms);
    }
    __imp__sub_00559E60(ctx, base);
}

void sub_00F81C60(dfd::rt::X86Context& ctx, uint8_t* base) {
    static int c = 0;
    uint32_t self = ctx.ecx;
    __imp__sub_00F81C60(ctx, base);
    if (++c <= 8 || c == 60 || c == 120) {
        std::fprintf(stderr, "[SAVE-POLL #%d] self=0x%08X (+0C=%08X +10=%08X +14=%08X +18=%08X) -> eax=%u\n",
                     c, self,
                     self ? ds1::rd32(base, self + 0x0Cu) : 0,
                     self ? ds1::rd32(base, self + 0x10u) : 0,
                     self ? ds1::rd32(base, self + 0x14u) : 0,
                     self ? ds1::rd32(base, self + 0x18u) : 0,
                     ctx.eax);
    }
}

void sub_00F95410(dfd::rt::X86Context& ctx, uint8_t* base) {
    static int c = 0;
    uint32_t out_wstr = ds1::rd32(base, ctx.esp + 4u);
    __imp__sub_00F95410(ctx, base);
    if (++c <= 5) {
        uint32_t len = ds1::rd32(base, out_wstr + 0x14u);
        uint32_t cap = ds1::rd32(base, out_wstr + 0x18u);
        uint32_t ptr = (cap >= 8) ? ds1::rd32(base, out_wstr + 0x04u) : (out_wstr + 0x04u);
        char ascii[256] = {};
        for (uint32_t i = 0; i < len && i < 255; ++i) {
            uint16_t ch = 0;
            std::memcpy(&ch, base + ptr + i * 2u, 2);
            ascii[i] = (ch < 128) ? static_cast<char>(ch) : '?';
        }
        std::fprintf(stderr, "[SAVE-PATH #%d] len=%u cap=%u path=\"%s\"\n", c, len, cap, ascii);
    }
}
} // extern "C"
