// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

// Estado de controle do jogador no DS1 PC (PTDE), para a troca automatica A·MENU <-> COMB do overlay de toque.
//
// Espelho, para o DARKSOULS.exe (x86 32-bit, little-endian), do ProbeDs1State da versao Xbox
// (app/src/main/cpp/game_state_jni.cpp). O motor e o mesmo; os enderecos abaixo saem do proprio EXE:
//
//   WorldChrMan*  = *(uint32_t*)0x0137D644
//     sub_00D60F50 (funcao ESD "IsLivePlayer", registrada em 0x0108A700): ecx=[0x137D644]; ecx=[ecx+0x3C];
//                  al = ([ecx+0x70] == 0)  -> PlayerIns = WorldChrMan+0x3C, deadFlag = PlayerIns+0x70
//     sub_00D6C360 (busca ChrIns por id): id 10000 (0x2710) -> [[0x137D644]+0x3C] (o PlayerIns)
//     sub_00D5FA80 (funcao ESD "GetHp", registrada em 0x01089880): [sub_00D6C360(id)+0x2D4]
//                  -> hp = PlayerIns+0x2D4 (no Xbox era +0x2D0)
//   MenuMan*      = *(uint32_t*)0x013786D0
//     sub_00C2ABE0 = mascara do IsShowMenu (funcao ESD "IsShowMenu" -> functor 0x012E1BA4 -> sub_00D5EA90,
//                  que devolve mascara != 0). Os campos sao os do Xbox deslocados em +8 bytes
//                  (Xbox slot(i) = +(i+5)*4; os kDirectOffsets do Xbox viram os bits extras do PC).
//     sub_00515BF0 = [MenuMan+0x2E0] != 0 || byte[0x013786E1] != 0   (usado no bit 0x08000000)
//     sub_00C11200 = [MenuMan+0x2DC] != 0 && byte[0x013786F4] != 0   (usado no bit 0x08000000)
//     sub_00D5DA20 (funcao ESD "IsShow_CampMenu" -> functor 0x012E1C6C): [MenuMan+0x210] == 1
//                  (no Xbox: MenuMan+520 = 0x208)
//   RemoMan*      = *(uint32_t*)0x01378490 (cutscene/remo; sub_00D66440 "RequestRemo" chama sub_00EE1950 nele)
//     sub_00EE16E0 = [RemoMan+0xE4] (id da remo em reproducao; gravado em sub_00EE20AF, zerado ao terminar)
//     sub_00EE16C0 = byte [RemoMan+0xE8]; mesmos offsets do Xbox (+0xE4 / +0xE8)
//
// Toda leitura de memoria guest passa por process_vm_readv (ou pipe como reserva), que devolve erro em vez
// de SIGSEGV quando o ponteiro aponta para pagina nao comprometida (PROT_NONE) da reserva de 4 GB.

#include "ds1_runtime.hpp"

#include <atomic>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>

#include <fcntl.h>
#include <sys/uio.h>
#include <unistd.h>

namespace ds1 {

namespace {

constexpr uint32_t kWorldChrManPtr = 0x0137D644u;
constexpr uint32_t kMenuManPtr = 0x013786D0u;
constexpr uint32_t kRemoManPtr = 0x01378490u;
constexpr uint32_t kMenuFlag8 = 0x01378622u;       // sub_00C2ABE0 bit 0x8
constexpr uint32_t kMenuFlag10000000 = 0x013786C8u; // sub_00C2ABE0 bit 0x10000000
constexpr uint32_t kMenuFlagE1 = 0x013786E1u;      // sub_00515BF0
constexpr uint32_t kMenuFlagF4 = 0x013786F4u;      // sub_00C11200

constexpr uint32_t kPlayerInsOff = 0x3Cu;
constexpr uint32_t kDeadFlagOff = 0x70u;
constexpr uint32_t kHpOff = 0x2D4u;
constexpr uint32_t kCampMenuOff = 0x210u;
constexpr uint32_t kMenuManSpan = 0x2E4u; // maior campo lido: +0x2E0 (sub_00515BF0)
constexpr uint32_t kRemoIdOff = 0xE4u;
constexpr uint32_t kRemoFlagOff = 0xE8u;

std::atomic<uint8_t*> g_guest_base{nullptr};

// 0 = ainda nao testado, 1 = process_vm_readv funciona, 2 = usa pipe
std::atomic<int> g_read_mode{0};
std::mutex g_pipe_mtx;
int g_pipe[2] = {-1, -1};

bool read_via_pipe(const void* src, void* dst, size_t n) {
    std::lock_guard<std::mutex> lk(g_pipe_mtx);
    if (g_pipe[0] < 0) {
        if (::pipe2(g_pipe, O_CLOEXEC | O_NONBLOCK) != 0) {
            g_pipe[0] = g_pipe[1] = -1;
            return false;
        }
    }
    // write() valida o ponteiro de origem no kernel (EFAULT) sem gerar sinal.
    const ssize_t w = ::write(g_pipe[1], src, n);
    if (w <= 0) return false;
    const ssize_t r = ::read(g_pipe[0], dst, static_cast<size_t>(w));
    return w == static_cast<ssize_t>(n) && r == w;
}

// Copia n bytes do host (dentro da reserva guest) sem risco de SIGSEGV.
bool host_safe_read(const void* src, void* dst, size_t n) {
    int mode = g_read_mode.load(std::memory_order_relaxed);
    if (mode != 2) {
        iovec local{dst, n};
        iovec remote{const_cast<void*>(src), n};
        const ssize_t r = ::process_vm_readv(::getpid(), &local, 1, &remote, 1, 0);
        if (r == static_cast<ssize_t>(n)) {
            if (mode == 0) g_read_mode.store(1, std::memory_order_relaxed);
            return true;
        }
        if (r >= 0 || errno == EFAULT || errno == ESRCH) return false; // pagina invalida: falha normal
        // ENOSYS/EPERM: a syscall nao esta disponivel; passa a usar o pipe.
        g_read_mode.store(2, std::memory_order_relaxed);
    }
    return read_via_pipe(src, dst, n);
}

bool guest_read(uint32_t va, void* out, uint32_t n) {
    uint8_t* base = g_guest_base.load(std::memory_order_acquire);
    if (!base || n == 0) return false;
    if (va < 0x00010000u || static_cast<uint64_t>(va) + n > 0xFFFF0000ull) return false;
    return host_safe_read(base + va, out, n);
}

bool guest_r32(uint32_t va, uint32_t& out) {
    return guest_read(va, &out, 4u);
}

bool guest_r8(uint32_t va, uint8_t& out) {
    return guest_read(va, &out, 1u);
}

bool plausible_ptr(uint32_t p) {
    return p >= 0x00010000u && p < 0xF0000000u && (p & 3u) == 0u;
}

inline uint32_t field32(const uint8_t* blk, uint32_t off) {
    uint32_t v = 0;
    std::memcpy(&v, blk + off, 4);
    return v;
}

struct Ds1PcStateInfo {
    uint32_t world_chr_man = 0;
    uint32_t player_ins = 0;
    int32_t hp = -1;
    uint32_t dead_flag = 0;
    uint32_t menu_man = 0;
    uint32_t menu_mask = 0;
    uint32_t camp_menu = 0;
    uint32_t remo_man = 0;
    uint8_t remo_flag = 0;
    uint32_t remo_id = 0;
    int result = -1; // -1 = guest ainda nao carregado, 0 = menu/sem controle, 1 = gameplay livre
};

// Espelho de sub_00C2ABE0 (IsShowMenu). m = bloco [MenuMan, MenuMan+0x2E4).
uint32_t menu_mask_from_block(const uint8_t* m) {
    auto nz = [&](uint32_t off) { return field32(m, off) != 0u; };
    auto flag = [&](uint32_t va) {
        uint8_t b = 0;
        return guest_r8(va, b) && b != 0u;
    };
    uint32_t mask = 0;
    if (nz(0x24)) mask |= 0x00000200u;
    if (nz(0x28)) mask |= 0x00000001u;
    if (nz(0x60) || flag(kMenuFlag8)) mask |= 0x00000008u;
    const bool s515bf0 = nz(0x2E0) || flag(kMenuFlagE1);
    const bool sc11200 = nz(0x2DC) && flag(kMenuFlagF4);
    if (nz(0xC4) || nz(0x68) || nz(0x108) || s515bf0 || sc11200) mask |= 0x08000000u;
    if (nz(0x64)) mask |= 0x00000004u;
    if (nz(0x98)) mask |= 0x00000800u;
    if (nz(0xE8)) mask |= 0x40000000u;
    if (nz(0xA0)) mask |= 0x00000020u;
    if (nz(0x9C)) mask |= 0x00000010u;
    if (nz(0x88)) mask |= 0x00000400u;
    if (nz(0x3C)) mask |= 0x00000040u;
    const uint32_t s40 = field32(m, 0x40);
    if (s40 == 4u) mask |= 0x00000080u;
    if (s40 >= 1u && s40 <= 3u) mask |= 0x00080000u;
    if (nz(0xEC)) mask |= 0x00100000u;
    if (nz(0x48)) mask |= 0x00001000u;
    if (nz(0x4C)) mask |= 0x00002000u;
    if (nz(0x50)) mask |= 0x00004000u;
    if (nz(0x11C)) mask |= 0x00000002u;
    if (nz(0xFC)) mask |= 0x02000000u;
    if (nz(0x120)) mask |= 0x00008000u;
    if (nz(0xAC)) mask |= 0x00010000u;
    if (nz(0xBC)) mask |= 0x00040000u;
    if (nz(0x70)) mask |= 0x00400000u;
    if (nz(0x78)) mask |= 0x00200000u;
    if (nz(0x80)) mask |= 0x00800000u;
    if (nz(0x84)) mask |= 0x01000000u;
    if (nz(0x5C)) mask |= 0x04000000u;
    if (nz(0xD8) || flag(kMenuFlag10000000)) mask |= 0x10000000u;
    if (nz(0x2C4)) mask |= 0x00000100u;
    return mask;
}

Ds1PcStateInfo probe_state() {
    Ds1PcStateInfo st;
    if (!g_guest_base.load(std::memory_order_acquire)) return st; // -1

    if (!guest_r32(kWorldChrManPtr, st.world_chr_man)) return st; // .data ainda nao mapeada: -1
    st.result = 0;
    if (!plausible_ptr(st.world_chr_man)) return st;
    if (!guest_r32(st.world_chr_man + kPlayerInsOff, st.player_ins) || !plausible_ptr(st.player_ins)) return st;
    uint32_t v = 0;
    if (guest_r32(st.player_ins + kHpOff, v)) st.hp = static_cast<int32_t>(v);
    guest_r32(st.player_ins + kDeadFlagOff, st.dead_flag);

    if (guest_r32(kRemoManPtr, st.remo_man) && plausible_ptr(st.remo_man)) {
        guest_r8(st.remo_man + kRemoFlagOff, st.remo_flag);
        guest_r32(st.remo_man + kRemoIdOff, st.remo_id);
    }

    if (guest_r32(kMenuManPtr, st.menu_man) && plausible_ptr(st.menu_man)) {
        uint8_t blk[kMenuManSpan];
        if (guest_read(st.menu_man, blk, kMenuManSpan)) {
            st.menu_mask = menu_mask_from_block(blk);
            st.camp_menu = field32(blk, kCampMenuOff);
        } else {
            st.menu_mask = 0xFFFFFFFFu; // MenuMan ilegivel: trata como menu aberto
        }
    }

    // Mesmo criterio do Xbox: vivo (hp > 0), sem remo em reproducao e sem menu/fogueira aberto.
    // O deadFlag (IsLivePlayer) fica so no diagnostico, como no Xbox.
    const bool alive = st.hp > 0;
    const bool in_cutscene = st.remo_id != 0u;
    const bool menu_open = st.menu_mask != 0u || st.camp_menu == 1u;
    st.result = (alive && !in_cutscene && !menu_open) ? 1 : 0;
    return st;
}

std::atomic<int> g_last_logged{-2};

} // namespace

void set_guest_state_base(uint8_t* base) {
    g_guest_base.store(base, std::memory_order_release);
}

int play_control_state() {
    const Ds1PcStateInfo st = probe_state();
    if (g_ds1_debug) {
        const int prev = g_last_logged.exchange(st.result, std::memory_order_relaxed);
        if (prev != st.result) {
            std::fprintf(stderr,
                         "[DS1-STATE] %d -> %d wcm=0x%08X pl=0x%08X hp=%d dead=%u menu=0x%08X mask=0x%08X camp=%u "
                         "remo=0x%08X id=%u flag=%u\n",
                         prev, st.result, st.world_chr_man, st.player_ins, st.hp, st.dead_flag, st.menu_man,
                         st.menu_mask, st.camp_menu, st.remo_man, st.remo_id, st.remo_flag);
        }
    }
    return st.result;
}

std::string debug_play_state() {
    const Ds1PcStateInfo st = probe_state();
    char buf[256];
    std::snprintf(buf, sizeof(buf),
                  "result=%d wcm=0x%08X player=0x%08X hp=%d dead=%u menuMan=0x%08X mask=0x%08X camp=%u "
                  "remoMan=0x%08X remoId=%u remoFlag=%u",
                  st.result, st.world_chr_man, st.player_ins, st.hp, st.dead_flag, st.menu_man, st.menu_mask,
                  st.camp_menu, st.remo_man, st.remo_id, st.remo_flag);
    return buf;
}

} // namespace ds1

extern "C" int ds1pc_play_control_state() {
    return ds1::play_control_state();
}
