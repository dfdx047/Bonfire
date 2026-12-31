// SPDX-License-Identifier: GPL-3.0-only
// FMOD Event System do Dark Souls PC, com som (P1).
//
// O motor (audio/osnd.c: leitura de .fev/.fsb, mistura, 3D) e o desenho desta camada sao de baey825-gif
// (github.com/baey825-gif/darksouls-odin-lite, fast/fmodhost.c, GPL-3.0). Ver audio/ORIGEM.md.
//
//  1. As 55 funcoes importadas de fmod_event.dll e fmodex.dll sao registradas pelo nome no runtime.
//  2. EventSystem, EventProject, EventGroup e EventCategory sao chamados pela vtable: objetos {vtable, handle} no guest.
//  3. As callbacks do jogo (arquivo e evento) rodam na mesma thread guest que chamou o FMOD.
//  4. A saida e AAudio, 48 kHz estereo float. A thread do AAudio so chama osnd_mix, nunca codigo do guest.
#include "ds1_runtime.hpp"
#include "audio/osnd.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdarg>
#include <cstdlib>
#include <deque>
#include <mutex>
#include <strings.h>
#include <thread>
#include <unordered_map>

#ifdef __ANDROID__
#include <aaudio/AAudio.h>
#include <pthread.h>
#include <unistd.h>
#endif

namespace ds1 {

namespace {

enum : uint32_t {
    kErrFileBad = 19, kErrFileNotFound = 23, kErrInvalidHandle = 36, kErrInvalidParam = 37, kErrMemory = 44,
    kErrUnsupported = 82, kErrEventNotFound = 91
};
enum : int { kSystem = 1, kProject, kGroup, kCategory };

osnd_system* g_snd = nullptr;
uint32_t g_vtables[5] = {};
uint32_t g_eventsys_obj = 0;
uint32_t g_fake = 0;  // memoria guest zerada para onde apontam os objetos que o jogo so repassa
uint32_t g_cb_open = 0, g_cb_close = 0, g_cb_read = 0, g_cb_seek = 0;
std::string g_media_path;
std::mutex g_mtx;

// Chamada FMOD em andamento nesta thread guest (as callbacks do jogo precisam dela).
thread_local X86Context* t_ctx = nullptr;
thread_local uint8_t* t_base = nullptr;
thread_local int t_depth = 0;

void note(const char* fmt, ...) {
    char text[600];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(text, sizeof(text), fmt, args);
    va_end(args);
    std::fprintf(stderr, "[DS1-SOM] %s\n", text);
}
#define NOTE_ONCE(...) do { static std::atomic<bool> said{false}; if (!said.exchange(true)) note(__VA_ARGS__); } while (0)

// ---- memoria guest
void put(uint8_t* base, uint32_t va, uint32_t v) { if (va) wr32(base, va, v); }
void putf(uint8_t* base, uint32_t va, float v) { if (va) std::memcpy(base + va, &v, 4); }
const char* cstr(const uint8_t* base, uint32_t va) { return va ? reinterpret_cast<const char*>(base + va) : nullptr; }
const osnd_vec3* vec3(const uint8_t* base, uint32_t va) {
    return va ? reinterpret_cast<const osnd_vec3*>(base + va) : nullptr;
}
float argf(X86Context& ctx, uint8_t* base, uint32_t idx) {
    const uint32_t bits = arg(ctx, base, idx);
    float v;
    std::memcpy(&v, &bits, 4);
    return v;
}
bool argb(X86Context& ctx, uint8_t* base, uint32_t idx) { return (arg(ctx, base, idx) & 0xFFu) != 0; }

uint32_t guest_alloc(uint32_t size) {
    const uint32_t va = dfd::rt::KernelState::instance().process_heap().alloc(size, true);
    if (!va) NOTE_ONCE("memoria do jogo esgotada");
    return va;
}
// Com g_mtx na mao. Objetos pequenos que duram a sessao inteira.
uint32_t guest_small(uint32_t size) {
    static uint32_t at = 0, left = 0;
    size = (size + 7u) & ~7u;
    if (size > 4096u) return guest_alloc(size);
    if (left < size) {
        at = guest_alloc(65536u);
        left = at ? 65536u : 0u;
        if (!at) return 0;
    }
    const uint32_t va = at;
    at += size;
    left -= size;
    return va;
}
// Texto do osnd (endereco de 64 bits) no guest; cada texto e criado uma vez.
uint32_t guest_str(uint8_t* base, const char* s) {
    static std::unordered_map<std::string, uint32_t>& known = *new std::unordered_map<std::string, uint32_t>();
    if (!s) return 0;
    std::lock_guard<std::mutex> lk(g_mtx);
    auto [it, fresh] = known.try_emplace(s, 0u);
    if (fresh || !it->second) {
        const uint32_t size = static_cast<uint32_t>(it->first.size() + 1);
        it->second = guest_small(size);
        if (it->second) std::memcpy(base + it->second, it->first.c_str(), size);
    }
    return it->second;
}

// ---- objetos com vtable: {vtable, handle do osnd}. O mesmo handle da sempre o mesmo endereco.
std::unordered_map<uint64_t, uint32_t>& wrapped() {
    static auto& m = *new std::unordered_map<uint64_t, uint32_t>();
    return m;
}
std::deque<uint32_t>& wrapped_free() {
    static auto& q = *new std::deque<uint32_t>();
    return q;
}
uint32_t wrap(uint8_t* base, int cls, uint32_t handle) {
    if (!handle) return 0;
    std::lock_guard<std::mutex> lk(g_mtx);
    uint32_t& va = wrapped()[(uint64_t(cls) << 32) | handle];
    if (!va) {
        // Os enderecos devolvidos ficam de quarentena: o jogo ainda pode chamar um objeto recem-descartado.
        if (wrapped_free().size() > 1024) {
            va = wrapped_free().front();
            wrapped_free().pop_front();
        } else {
            va = guest_small(16);
        }
        put(base, va, g_vtables[cls]);
        if (va) wr32(base, va + 4, handle);
    }
    return va;
}
// Ordem das travas: o osnd chama on_event com a trava dele e la se pega g_mtx. Por isso nunca chamar o osnd com g_mtx.
//
// Depois de descarregar um projeto: handle 0 faz o osnd responder "handle invalido" a quem usar o endereco antigo.
void sweep_wrapped(uint8_t* base) {
    std::vector<uint64_t> keys;
    {
        std::lock_guard<std::mutex> lk(g_mtx);
        keys.reserve(wrapped().size());
        for (const auto& [key, va] : wrapped()) keys.push_back(key);
    }
    std::erase_if(keys, [](uint64_t key) {
        const uint32_t handle = static_cast<uint32_t>(key);
        int index;
        const char* name;
        uint32_t r = 0;
        switch (static_cast<int>(key >> 32)) {
            case kProject: r = osnd_project_get_info(g_snd, handle, &index, &name); break;
            case kGroup: r = osnd_group_get_info(g_snd, handle, &index, &name); break;
            case kCategory: r = osnd_category_get_info(g_snd, handle, &index, &name); break;
        }
        return r != kErrInvalidHandle;
    });
    std::lock_guard<std::mutex> lk(g_mtx);
    for (const uint64_t key : keys) {
        const auto it = wrapped().find(key);
        if (it == wrapped().end()) continue;
        if (it->second) {
            wr32(base, it->second + 4, 0);
            wrapped_free().push_back(it->second);
        }
        wrapped().erase(it);
    }
}

// ---- objetos usados so pelas funcoes importadas: basta serem enderecos distintos.
uint32_t fake_system() { return g_fake; }
uint32_t fake_master() { return g_fake + 0x100; }
uint32_t fake_group() { return g_fake + 0x200; }
uint32_t fake_dsp() { return g_fake + 0x300; }
uint32_t fake_conn() { return g_fake + 0x400; }
uint32_t fake_sounds() { return g_fake + 0x1000; }
uint32_t fake_groups() { return g_fake + 0x3000; }
constexpr uint32_t kMaxSounds = 512, kMaxGroups = 2048;
static_assert(0x1000 + 16 * kMaxSounds <= 0x3000);

// Grupos de canais: so interessa quem esta ligado ao evento da mesa de mixagem (frpg_rev, a reverberacao). O grupo i
// fica em 16*i e a ponta de DSP dele em 16*i+8.
struct ChannelGroup { bool used; bool wet; uint32_t event; };
ChannelGroup g_groups[kMaxGroups];
ChannelGroup* group_of(uint32_t va) {
    const uint32_t i = (va - fake_groups()) / 16;
    return va >= fake_groups() && i < kMaxGroups && g_groups[i].used ? &g_groups[i] : nullptr;
}
// Com g_mtx na mao: o grupo do evento, ou um lugar vago para ele; -1 se a tabela esta cheia.
int group_slot(uint32_t event) {
    int slot = -1;
    for (uint32_t i = 0; i < kMaxGroups; ++i) {
        if (event && g_groups[i].used && g_groups[i].event == event) return static_cast<int>(i);
        if (slot < 0 && !g_groups[i].used) slot = static_cast<int>(i);
    }
    if (slot >= 0) g_groups[slot] = {true, false, event};
    return slot;
}
uint32_t new_group(uint32_t event) {
    int slot;
    {
        std::lock_guard<std::mutex> lk(g_mtx);
        slot = group_slot(event);
    }
    if (slot < 0) {  // recolhe os dos eventos que ja acabaram e tenta de novo
        std::vector<uint32_t> ended;
        {
            std::lock_guard<std::mutex> lk(g_mtx);
            for (const auto& g : g_groups) if (g.used && g.event) ended.push_back(g.event);
        }
        std::erase_if(ended, [](uint32_t e) {
            uint32_t state;
            return osnd_event_get_state(g_snd, e, &state) != OSND_ERR_INVALID_HANDLE;
        });
        std::lock_guard<std::mutex> lk(g_mtx);
        for (auto& g : g_groups) if (g.used && g.event && std::count(ended.begin(), ended.end(), g.event)) g.used = false;
        slot = group_slot(event);
    }
    if (slot < 0) { NOTE_ONCE("tabela de grupos de canais cheia"); return fake_group(); }
    return fake_groups() + 16 * static_cast<uint32_t>(slot);
}
void end_group(uint32_t event) {
    std::lock_guard<std::mutex> lk(g_mtx);
    for (auto& g : g_groups) if (g.used && g.event == event) g.used = false;
}

// ---- chamadas ao guest, na thread que chamou o FMOD, com uma copia do contexto dela (stdcall).
template <typename... Args>
uint32_t guest_call(uint32_t va, uint32_t esp, Args... values) {
    const std::array<uint32_t, sizeof...(Args)> args{static_cast<uint32_t>(values)...};
    X86Context sub = *t_ctx;
    sub.esp = ((esp ? esp : sub.esp) - 256u) & ~15u;
    sub.esp -= 4u * static_cast<uint32_t>(args.size());
    for (size_t i = 0; i < args.size(); ++i) wr32(t_base, sub.esp + 4u * static_cast<uint32_t>(i), args[i]);
    sub.esp -= 4u;
    wr32(t_base, sub.esp, 0xDEAD0001u);
    dfd::rt::Runtime::instance().dispatch_icall(sub, t_base, va);
    return sub.eax;
}
// Reserva espaco na pilha do guest abaixo de `esp`.
uint32_t guest_push(uint32_t& esp, const void* data, uint32_t size) {
    esp = (esp - size - 256u) & ~15u;
    if (data) std::memcpy(t_base + esp, data, size);
    else std::memset(t_base + esp, 0, size);
    return esp;
}

// ---- bancos (.fsb). O que vem da memoria e copiado: o jogo libera o buffer dele logo depois.
struct Sound {
    bool used = false;
    bool listed = false;
    std::vector<uint8_t> data;
    std::string file;
    std::string bank;
};
std::array<Sound, kMaxSounds>& sounds() {
    static auto& s = *new std::array<Sound, kMaxSounds>();
    return s;
}
Sound* sound_of(uint32_t va) {
    const uint32_t i = (va - fake_sounds()) / 16;
    return va >= fake_sounds() && i < kMaxSounds && sounds()[i].used ? &sounds()[i] : nullptr;
}
Sound* sound_of_bank(const std::string& bank) {
    for (auto& s : sounds()) if (s.used && !s.bank.empty() && !strcasecmp(s.bank.c_str(), bank.c_str())) return &s;
    return nullptr;
}
// O jogo registra "frpg_main.fsb"; o .fev procura "frpg_main".
std::string bank_name(const char* name) {
    std::string bank = name ? name : "";
    if (bank.size() > 4 && !strcasecmp(bank.c_str() + bank.size() - 4, ".fsb")) bank.resize(bank.size() - 4);
    return bank;
}
uint32_t bank_on(Sound& s, const std::string& bank) {
    s.bank = bank;
    if (s.data.empty()) return 0;  // banco em arquivo: aberto quando o osnd pedir
    const uint32_t r = osnd_register_bank_memory(g_snd, bank.c_str(), s.data.data(), static_cast<uint32_t>(s.data.size()));
    s.listed = r == 0;
    return r;
}
void bank_off(Sound& s) {
    if (s.listed) osnd_unregister_bank_memory(g_snd, s.bank.c_str());  // na volta, ninguem mais le s.data
    s.listed = false;
    s.bank.clear();
}

// ---- arquivos: pelas callbacks que o jogo deu em setFileSystem (os .fsb estao dentro dos dvdbnd*.bdt).
constexpr uint32_t kChunk = 0x8000;
struct File {
    bool used;
    uint32_t handle, user, size, pos, guest_pos, buffer, chunk_at, chunk_size;
};
File g_files[64];

int file_open(void*, const char* name, void** out, uint32_t* size) {
    if (!t_ctx || !g_cb_open) { NOTE_ONCE("arquivo pedido fora de uma thread do jogo: %s", name); return kErrFileBad; }
    const Sound* s = sound_of_bank(bank_name(name));
    const std::string path = s && !s->file.empty() ? s->file : g_media_path + name;
    File* f = nullptr;
    {
        std::lock_guard<std::mutex> lk(g_mtx);
        for (auto& candidate : g_files) if (!candidate.used) { f = &candidate; f->used = true; break; }
    }
    if (!f) return kErrMemory;
    if (!f->buffer) f->buffer = guest_alloc(kChunk);
    if (!f->buffer) { f->used = false; return kErrMemory; }
    uint32_t esp = t_ctx->esp;
    const uint32_t results = guest_push(esp, nullptr, 12);
    const uint32_t guest_path = guest_push(esp, path.c_str(), static_cast<uint32_t>(path.size() + 1));
    const uint32_t r = guest_call(g_cb_open, esp, guest_path, 0u, results, results + 4, results + 8);
    f->size = rd32(t_base, results);
    f->handle = rd32(t_base, results + 4);
    f->user = rd32(t_base, results + 8);
    if (r) { f->used = false; note("abrir %s: erro %u", path.c_str(), r); return static_cast<int>(r); }
    f->pos = f->guest_pos = f->chunk_at = f->chunk_size = 0;
    *out = f;
    *size = f->size;
    DS1_DLOG("[DS1-SOM] aberto %s, %u bytes\n", path.c_str(), f->size);
    return 0;
}
int64_t file_read(void*, void* handle, void* dst, uint32_t bytes) {
    File* f = static_cast<File*>(handle);
    if (!t_ctx) return -1;
    uint32_t got = 0;
    bool failed = false;
    while (bytes && f->pos < f->size) {
        if (f->pos - f->chunk_at < f->chunk_size) {
            const uint32_t n = std::min(bytes, f->chunk_at + f->chunk_size - f->pos);
            std::memcpy(static_cast<uint8_t*>(dst) + got, t_base + f->buffer + (f->pos - f->chunk_at), n);
            f->pos += n;
            got += n;
            bytes -= n;
            continue;
        }
        // 0x800: alinhamento que o jogo pede em setFileSystem. Nunca pedir alem do fim: a callback nao diz quanto leu.
        const uint32_t at = f->pos & ~0x7FFu;
        const uint32_t n = std::min(f->size - at, kChunk);
        f->chunk_size = 0;
        if (f->guest_pos != at && guest_call(g_cb_seek, 0, f->handle, at, f->user)) { f->guest_pos = ~0u; failed = true; break; }
        f->guest_pos = at;
        uint32_t esp = t_ctx->esp;
        const uint32_t result = guest_push(esp, nullptr, 4);
        if (guest_call(g_cb_read, esp, f->handle, f->buffer, n, result, f->user)) { f->guest_pos = ~0u; failed = true; break; }
        f->chunk_at = at;
        f->chunk_size = std::min(rd32(t_base, result), n);
        f->guest_pos = at + f->chunk_size;
        if (f->pos - f->chunk_at >= f->chunk_size) { failed = true; break; }
    }
    return failed && !got ? int64_t(-1) : int64_t(got);
}
int file_seek(void*, void* handle, uint32_t pos) {
    File* f = static_cast<File*>(handle);
    if (pos > f->size) return 1;
    f->pos = pos;
    return 0;
}
void file_close(void*, void* handle) {
    File* f = static_cast<File*>(handle);
    if (t_ctx && g_cb_close) guest_call(g_cb_close, 0, f->handle, f->user);
    else note("arquivo fechado fora de uma thread do jogo");
    f->used = false;
}

// ---- callbacks de evento: o osnd so anota (esta com a trava dele); o jogo e chamado quando a funcao FMOD vai voltar.
struct PendingCall { uint32_t event, type, param, callback, user; };
std::deque<PendingCall>& pending() {
    static auto& q = *new std::deque<PendingCall>();
    return q;
}
std::atomic<int> g_pending_count{0};
osnd_result on_event(osnd_system*, osnd_event event, osnd_cbtype type, void* p1, void*, void* user) {
    // O jogo so olha SYNCPOINT (0), EVENTFINISHED (4) e EVENTSTARTED (9).
    if (type != 0 && type != OSND_CB_EVENTFINISHED && type != OSND_CB_EVENTSTARTED) return OSND_OK;
    const uint64_t packed = reinterpret_cast<uint64_t>(user);
    const uint32_t param = type == 0 && t_base ? guest_str(t_base, static_cast<const char*>(p1)) : 0;
    std::lock_guard<std::mutex> lk(g_mtx);
    pending().push_back({event, uint32_t(type), param, uint32_t(packed >> 32), uint32_t(packed)});
    g_pending_count.store(static_cast<int>(pending().size()), std::memory_order_release);
    return OSND_OK;
}
void forget_event(uint32_t event) {
    std::lock_guard<std::mutex> lk(g_mtx);
    for (auto& c : pending()) if (c.event == event) c.callback = 0;
}
void deliver_pending() {
    for (;;) {
        PendingCall c{};
        {
            std::lock_guard<std::mutex> lk(g_mtx);
            if (pending().empty()) return;
            c = pending().front();
            pending().pop_front();
            g_pending_count.store(static_cast<int>(pending().size()), std::memory_order_release);
        }
        if (c.callback) guest_call(c.callback, 0, c.event, c.type, c.param, 0u, c.user);
    }
}

// ---- saida
std::atomic<bool> g_out_paused{false};
std::atomic<float> g_out_gain{1.f};
#ifdef __ANDROID__
std::thread g_out_thread;
std::atomic<bool> g_out_run{false}, g_out_lost{false};
std::atomic<uint64_t> g_out_frames{0};

// Diagnostico: DS1_PC_SOM_WAV=arquivo grava tudo o que foi para a saida (PCM16, 48 kHz, estereo, ate 10 min). A thread
// do AAudio so copia para o anel; quem escreve no disco e a out_watch.
class Recorder {
public:
    void open() {
        const char* path = std::getenv("DS1_PC_SOM_WAV");
        if (!path || !*path || !(file_ = std::fopen(path, "wb"))) return;
        ring_.resize(kRing);
        header(0);
        on_.store(true, std::memory_order_release);
    }
    void put(const float* v, uint32_t count) {
        if (!on_.load(std::memory_order_acquire)) return;
        const uint64_t w = write_.load(std::memory_order_relaxed);
        for (uint32_t i = 0; i < count; ++i) ring_[(w + i) % kRing] = int16_t(std::clamp(v[i], -1.f, 1.f) * 32767.f);
        write_.store(w + count, std::memory_order_release);
    }
    void drain() {
        if (!file_ || read_ > kMaxSamples) return;
        const uint64_t w = write_.load(std::memory_order_acquire);
        for (; read_ < w; ++read_) std::fwrite(&ring_[read_ % kRing], 2, 1, file_);
        header(static_cast<uint32_t>(read_ * 2));
    }

private:
    static constexpr uint32_t kRing = 48000 * 2 * 4;
    static constexpr uint64_t kMaxSamples = 48000ull * 2 * 600;
    void header(uint32_t bytes) {
        const uint32_t h[11] = {0x46464952, bytes + 36, 0x45564157, 0x20746D66, 16, 0x00020001, 48000, 192000, 0x00100004,
                                0x61746164, bytes};
        std::fseek(file_, 0, SEEK_SET);
        std::fwrite(h, sizeof(h), 1, file_);
        std::fseek(file_, 0, SEEK_END);
        std::fflush(file_);
    }
    std::FILE* file_ = nullptr;
    std::vector<int16_t> ring_;
    std::atomic<bool> on_{false};
    std::atomic<uint64_t> write_{0};
    uint64_t read_ = 0;
};
Recorder g_recorder;

aaudio_data_callback_result_t out_fill(AAudioStream*, void*, void* out, int32_t frames) {
    if (g_out_paused.load(std::memory_order_relaxed)) std::memset(out, 0, size_t(frames) * 8);
    else osnd_mix(g_snd, static_cast<float*>(out), frames);
    const float to = g_out_gain.load(std::memory_order_relaxed);
    static float gain = 1.f;  // so esta thread; muda aos poucos para nao estalar
    if (gain != 1.f || to != 1.f) {
        const float step = (to - gain) / float(frames);
        float* f = static_cast<float*>(out);
        for (int32_t i = 0; i < frames; ++i) {
            gain += step;
            f[2 * i] *= gain;
            f[2 * i + 1] *= gain;
        }
        gain = to;
    }
    g_recorder.put(static_cast<const float*>(out), uint32_t(frames) * 2);
    g_out_frames.fetch_add(uint64_t(frames), std::memory_order_relaxed);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
void out_error(AAudioStream*, void*, aaudio_result_t) { g_out_lost.store(true); }  // fechar aqui trava; a thread fecha

AAudioStream* out_open() {
    AAudioStreamBuilder* b = nullptr;
    AAudioStream* stream = nullptr;
    if (AAudio_createStreamBuilder(&b)) return nullptr;
    AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSampleRate(b, 48000);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_SONIFICATION);
    AAudioStreamBuilder_setDataCallback(b, out_fill, nullptr);
    AAudioStreamBuilder_setErrorCallback(b, out_error, nullptr);
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &stream);
    AAudioStreamBuilder_delete(b);
    if (r) { note("AAudio nao abriu: %s", AAudio_convertResultToText(r)); return nullptr; }
    const int burst = AAudioStream_getFramesPerBurst(stream);
    AAudioStream_setBufferSizeInFrames(stream, burst * 4);
    g_out_lost.store(false);
    r = AAudioStream_requestStart(stream);
    note("AAudio %d Hz, burst %d, buffer %d de %d: %s", AAudioStream_getSampleRate(stream), burst,
         AAudioStream_getBufferSizeInFrames(stream), AAudioStream_getBufferCapacityInFrames(stream),
         AAudio_convertResultToText(r));
    if (r) { AAudioStream_close(stream); return nullptr; }
    return stream;
}
// Abre, reabre quando a saida muda (fone, bluetooth) e aumenta o buffer quando ha falhas.
void out_watch() {
    pthread_setname_np(pthread_self(), "ds1-som");
    g_recorder.open();
    AAudioStream* stream = nullptr;
    int gaps = 0, still = 0, quiet = 0, ticks = 0;
    uint64_t last = 0;
    const auto close = [&] {
        if (!stream) return;
        AAudioStream_requestStop(stream);
        AAudioStream_close(stream);
        stream = nullptr;
    };
    while (g_out_run.load()) {
        if (g_out_paused.load()) {
            if (stream && ++quiet > 3) close();
            usleep(100000);
            if (!stream) continue;
        } else {
            quiet = 0;
        }
        if (!stream) {
            stream = out_open();
            gaps = still = 0;
            last = g_out_frames.load();
            if (!stream) { usleep(500000); continue; }
        }
        usleep(200000);
        g_recorder.drain();
        const int xruns = AAudioStream_getXRunCount(stream);
        if (xruns > gaps) {
            gaps = xruns;
            const int want = AAudioStream_getBufferSizeInFrames(stream) + AAudioStream_getFramesPerBurst(stream);
            if (want <= AAudioStream_getBufferCapacityInFrames(stream) && want <= 6000)
                note("%d falhas de audio, buffer %d", xruns, AAudioStream_setBufferSizeInFrames(stream, want));
        }
        const uint64_t now = g_out_frames.load();
        still = now == last ? still + 1 : 0;
        last = now;
        if (g_out_lost.load() || still > 10) {
            note("saida de audio perdida, reabrindo");
            close();
        }
        if (++ticks % 25 == 0) {  // a cada ~5 s
            osnd_stats st{};
            osnd_get_stats(g_snd, &st);
            note("vozes %d (max %d), eventos %d, streams %d, sem dados %u, vozes negadas %u, pico %.2f, falhas %d",
                 st.voices_active, st.voices_peak, st.events_playing, st.streams, st.stream_starved, st.voices_failed,
                 st.peak, gaps);
        }
    }
    close();
}
void out_start() {
    if (g_out_run.exchange(true)) return;
    g_out_thread = std::thread(out_watch);
}
void out_stop() {
    if (!g_out_run.exchange(false)) return;
    g_out_thread.join();
}
#else
void out_start() {}
void out_stop() {}
#endif

// ---- entrada e saida das funcoes chamadas pelo jogo. arg 0 = this; o retorno e um FMOD_RESULT.
struct Call {
    Call(X86Context& ctx, uint8_t* base) : prev_ctx(t_ctx), prev_base(t_base) { t_ctx = &ctx; t_base = base; ++t_depth; }
    void finish(X86Context& ctx, uint32_t nargs, uint32_t result, const char* what) {
        if (t_depth == 1 && g_pending_count.load(std::memory_order_acquire) > 0) deliver_pending();
        // 36 e resposta normal: o jogo usa para saber que o evento acabou.
        if (g_ds1_debug && result && result != kErrInvalidHandle) {
            static std::atomic<int> said{0};
            if (said.fetch_add(1) < 200) note("%s = %u", what, result);
        }
        --t_depth;
        t_ctx = prev_ctx;
        t_base = prev_base;
        ret_stdcall(ctx, nargs, result);
    }
    X86Context* prev_ctx;
    uint8_t* prev_base;
};
#define FMOD_API(name, nargs)                                        \
    uint32_t name##_impl(X86Context& ctx, uint8_t* base);            \
    void name(X86Context& ctx, uint8_t* base) {                      \
        Call call(ctx, base);                                        \
        const uint32_t result = g_snd ? name##_impl(ctx, base) : kErrInvalidHandle; \
        call.finish(ctx, nargs, result, #name);                      \
    }                                                                \
    uint32_t name##_impl([[maybe_unused]] X86Context& ctx, [[maybe_unused]] uint8_t* base)
#define A(i) arg(ctx, base, (i))

template <typename Fn>
uint32_t out_handle(uint8_t* base, uint32_t to, Fn fn) {
    uint32_t h = 0;
    const uint32_t r = fn(&h);
    put(base, to, r ? 0 : h);
    return r;
}
template <typename Fn>
uint32_t out_object(uint8_t* base, uint32_t to, int cls, Fn fn) {
    uint32_t h = 0;
    const uint32_t r = fn(&h);
    put(base, to, r ? 0 : wrap(base, cls, h));
    return r;
}
template <typename Fn>
uint32_t out_int(uint8_t* base, uint32_t to, Fn fn) {
    int v = 0;
    const uint32_t r = fn(&v);
    put(base, to, r ? 0 : uint32_t(v));
    return r;
}
template <typename Fn>
uint32_t out_info(uint8_t* base, uint32_t index_to, uint32_t name_to, Fn fn) {
    int index = 0;
    const char* name = nullptr;
    const uint32_t r = fn(&index, &name);
    if (!r) {
        put(base, index_to, uint32_t(index));
        if (name_to) put(base, name_to, guest_str(base, name));
    }
    return r;
}
uint32_t mode_of(uint32_t mode) { return mode & 7u; }  // 8 (USERDSP) nao existe no osnd

// Event
FMOD_API(ev_start, 1) {
    if (g_ds1_debug) {
        int index;
        const char* name = nullptr;
        osnd_event_get_info(g_snd, A(0), &index, &name, nullptr);
        note("toca %s", name ? name : "?");
    }
    return osnd_event_start(g_snd, A(0));
}
FMOD_API(ev_stop, 2) { return osnd_event_stop(g_snd, A(0), argb(ctx, base, 1)); }
FMOD_API(ev_state, 2) {
    uint32_t state = 0;
    const uint32_t r = osnd_event_get_state(g_snd, A(0), &state);
    put(base, A(1), r ? 0 : state);
    return r;
}
FMOD_API(ev_set_paused, 2) { return osnd_event_set_paused(g_snd, A(0), argb(ctx, base, 1)); }
FMOD_API(ev_get_paused, 2) {
    int paused = 0;
    const uint32_t r = osnd_event_get_paused(g_snd, A(0), &paused);
    if (A(1)) base[A(1)] = !r && paused;  // bool: 1 byte
    return r;
}
FMOD_API(ev_mute, 2) { return osnd_event_set_mute(g_snd, A(0), argb(ctx, base, 1)); }
FMOD_API(ev_volume, 2) { return osnd_event_set_volume(g_snd, A(0), argf(ctx, base, 1)); }
FMOD_API(ev_pitch, 3) { return osnd_event_set_pitch(g_snd, A(0), argf(ctx, base, 1), int(A(2))); }
FMOD_API(ev_3d, 4) {
    return osnd_event_set_3d_attributes(g_snd, A(0), vec3(base, A(1)), vec3(base, A(2)), vec3(base, A(3)));
}
FMOD_API(ev_category, 2) {
    return out_object(base, A(1), kCategory, [&](uint32_t* h) { return osnd_event_get_category(g_snd, A(0), h); });
}
FMOD_API(ev_parent, 2) {
    return out_object(base, A(1), kGroup, [&](uint32_t* h) { return osnd_event_get_parent_group(g_snd, A(0), h); });
}
FMOD_API(ev_num_params, 2) {
    return out_int(base, A(1), [&](int* n) { return osnd_event_get_num_parameters(g_snd, A(0), n); });
}
FMOD_API(ev_param_at, 3) {
    return out_handle(base, A(2), [&](uint32_t* h) { return osnd_event_get_parameter_by_index(g_snd, A(0), int(A(1)), h); });
}
FMOD_API(ev_param, 3) {
    return out_handle(base, A(2), [&](uint32_t* h) { return osnd_event_get_parameter(g_snd, A(0), cstr(base, A(1)), h); });
}
FMOD_API(pa_info, 3) {
    return out_info(base, A(1), A(2), [&](int* i, const char** n) { return osnd_param_get_info(g_snd, A(0), i, n); });
}
FMOD_API(pa_set, 2) { return osnd_param_set_value(g_snd, A(0), argf(ctx, base, 1)); }
FMOD_API(pa_get, 2) {
    float v = 0;
    const uint32_t r = osnd_param_get_value(g_snd, A(0), &v);
    putf(base, A(1), v);
    return r;
}
FMOD_API(ev_callback, 3) {
    const uint32_t event = A(0), callback = A(1);
    if (!callback) forget_event(event);
    return osnd_event_set_callback(g_snd, event, callback ? on_event : nullptr,
                                   callback ? reinterpret_cast<void*>(uint64_t(callback) << 32 | A(2)) : nullptr);
}
FMOD_API(ev_prop_at, 4) {
    uint64_t v[4] = {};
    if (!A(2)) return kErrInvalidParam;
    const uint32_t r = osnd_event_get_property_by_index(g_snd, A(0), int(A(1)), v, argb(ctx, base, 3));
    if (!r) put(base, A(2), A(1) == OSND_PROP_NAME ? guest_str(base, reinterpret_cast<const char*>(v[0])) : uint32_t(v[0]));
    return r;
}
FMOD_API(ev_prop, 4) {
    uint64_t v[4] = {};
    if (!A(1) || !A(2)) return kErrInvalidParam;
    const uint32_t r = osnd_event_get_property(g_snd, A(0), cstr(base, A(1)), v, argb(ctx, base, 3));
    if (!r) put(base, A(2), uint32_t(v[0]));  // o jogo so pergunta propriedades numericas
    return r;
}
FMOD_API(ev_set_prop_at, 4) {
    const uint32_t v[2] = {A(2) ? rd32(base, A(2)) : 0u, 0u};
    return osnd_event_set_property_by_index(g_snd, A(0), int(A(1)), v, argb(ctx, base, 3));
}
FMOD_API(ev_info, 4) {
    osnd_event_info q{};
    int index = 0;
    const char* name = nullptr;
    const uint32_t event = A(0), o = A(3);
    const uint32_t r = osnd_event_get_info(g_snd, event, &index, &name, &q);
    if (r) return r;
    put(base, A(1), uint32_t(index));
    if (A(2)) put(base, A(2), guest_str(base, name));
    if (!o) return 0;
    // FMOD_EVENT_INFO: 0x14 = maxwavebanks na entrada, numwavebanks na saida; 0x18 = lista de 0x120 bytes por banco.
    const uint32_t max = std::min(rd32(base, o + 0x14), 32u);
    const uint32_t list = rd32(base, o + 0x18), instances = rd32(base, o + 0x2C), guid = rd32(base, o + 0x30);
    static thread_local osnd_bank_info banks[32];
    int n = 0;
    if (!osnd_event_get_banks(g_snd, event, banks, int(max), &n) && list) {
        for (uint32_t i = 0; i < std::min(uint32_t(std::max(n, 0)), max); ++i) {
            uint8_t* w = base + list + 0x120u * i;
            std::memset(w, 0, 0x120);
            std::memcpy(w, banks[i].name, strnlen(banks[i].name, 255));
            wr32(base, list + 0x120u * i + 0x11Cu, uint32_t(banks[i].type));
        }
    }
    wr32(base, o, 0);
    wr32(base, o + 0x04, uint32_t(q.position_ms));
    wr32(base, o + 0x08, uint32_t(q.length_ms));
    wr32(base, o + 0x0C, uint32_t(q.channels_playing));
    wr32(base, o + 0x10, uint32_t(q.instances_active));
    wr32(base, o + 0x14, std::min(uint32_t(std::max(n, 0)), max));
    wr32(base, o + 0x1C, q.project_id);
    wr32(base, o + 0x20, q.system_id);
    putf(base, o + 0x24, q.audibility);
    wr32(base, o + 0x28, instances ? 0 : uint32_t(q.instances_active));
    if (guid) std::memcpy(base + guid, q.guid, 16);
    return 0;
}

// O jogo desliga a linha de DSP de cada evento e a religa no grupo dele. O osnd nao tem linha de DSP: so interessa saber
// quais grupos vao para a mesa de reverberacao. setMix(0) nao quer dizer "sem som".
FMOD_API(ev_channel_group, 2) {
    uint32_t state = 0;
    const uint32_t r = osnd_event_get_state(g_snd, A(0), &state);
    put(base, A(1), r || (state & OSND_STATE_INFOONLY) ? 0 : new_group(A(0)));
    return r;
}
FMOD_API(cg_dsp_head, 2) {
    put(base, A(1), group_of(A(0)) || A(0) == fake_master() ? A(0) + 8 : fake_dsp());
    return 0;
}
FMOD_API(cg_num_channels, 2) { put(base, A(1), 0); return 0; }
FMOD_API(cg_channel, 3) { put(base, A(2), 0); return kErrInvalidParam; }
FMOD_API(cg_num_groups, 2) { put(base, A(1), 0); return 0; }
FMOD_API(cg_volume, 2) { return A(0) == fake_master() ? osnd_set_master_volume(g_snd, argf(ctx, base, 1)) : 0; }
FMOD_API(cg_release, 1) {
    if (ChannelGroup* g = group_of(A(0))) g->used = false;
    return 0;
}
FMOD_API(dsp_link, 4) {  // getInput e getOutput
    put(base, A(2), fake_dsp());
    put(base, A(3), fake_conn());
    return 0;
}
FMOD_API(dsp_num_inputs, 2) { put(base, A(1), 0); return 0; }
FMOD_API(dsp_add_input, 3) {
    ChannelGroup *to = group_of(A(0)), *from = group_of(A(1));
    put(base, A(2), fake_conn());
    if (to && from) {
        if (to->event && !from->event) from->wet = true;                 // grupo do jogo -> evento da mesa
        else if (!to->event && from->event) osnd_event_set_reverb_send(g_snd, from->event, to->wet ? 1.f : 0.f);
    }
    return 0;
}
FMOD_API(dsp_disconnect_all, 3) {
    ChannelGroup* g = group_of(A(0));
    if (g && argb(ctx, base, 2)) g->wet = false;
    return 0;
}
FMOD_API(dsp_info, 6) {
    if (A(1)) base[A(1)] = 0;
    for (uint32_t i = 2; i < 6; ++i) put(base, A(i), 0);
    return 0;
}

// System
FMOD_API(sy_create_group, 3) { put(base, A(2), new_group(0)); return 0; }
FMOD_API(sy_master_group, 2) { put(base, A(1), fake_master()); return 0; }
FMOD_API(sy_software_format, 7) {
    // 48 kHz, PCM16, 2 saidas, ate 8 entradas, interpolacao linear, 16 bits
    const uint32_t v[6] = {48000, 2, 2, 8, 1, 16};
    for (uint32_t i = 0; i < 6; ++i) put(base, A(1 + i), v[i]);
    return 0;
}
FMOD_API(sy_driver_caps, 6) {
    const uint32_t v[4] = {0, 48000, 48000, 2};  // caps, taxa minima e maxima, estereo
    for (uint32_t i = 0; i < 4; ++i) put(base, A(2 + i), v[i]);
    return 0;
}
FMOD_API(sy_output_handle, 2) { put(base, A(1), 0); return 0; }
FMOD_API(sy_file_system, 6) {
    g_cb_open = A(1);
    g_cb_close = A(2);
    g_cb_read = A(3);
    g_cb_seek = A(4);
    return 0;
}
FMOD_API(sy_create_sound, 5) {
    const uint32_t source = A(1), mode = A(2), info = A(3), to = A(4);
    put(base, to, 0);
    if (!source) return kErrInvalidParam;
    Sound* s = nullptr;
    {
        std::lock_guard<std::mutex> lk(g_mtx);
        for (auto& candidate : sounds()) if (!candidate.used) { s = &candidate; *s = Sound{}; s->used = true; break; }
    }
    if (!s) return kErrMemory;
    if (mode & 0x800u) {  // FMOD_OPENMEMORY; o tamanho esta em FMOD_CREATESOUNDEXINFO+4
        const uint32_t size = info ? rd32(base, info + 4) : 0;
        if (!size) { s->used = false; return kErrInvalidParam; }
        s->data.assign(base + source, base + source + size);
    } else {
        s->file = cstr(base, source);
    }
    put(base, to, fake_sounds() + 16u * uint32_t(s - sounds().data()));
    return 0;
}
FMOD_API(so_release, 1) {
    Sound* s = sound_of(A(0));
    if (!s) return kErrInvalidHandle;
    bank_off(*s);
    *s = Sound{};
    return 0;
}

template <uint32_t NArgs>
void fmod_ok(X86Context& ctx, uint8_t*) { ret_stdcall(ctx, NArgs, 0); }

// ---- metodos virtuais. Numero de argumentos (com this) lido do fmod_event.dll original.
constexpr uint8_t kArgsSystem[] = {5,1,1,2,2,2,2,2,2,4,1,3,3,2,3,3,2,2,4,4,4,4,4,2,2,2,4,4,2,2,2,2,2,2,6,6,2,2,4,3,5};
constexpr uint8_t kArgsProject[] = {1,3,4,4,2,4,4,2,6,2,2,2,5};
constexpr uint8_t kArgsGroup[] = {3,3,3,4,4,2,2,2,4,4,2,3,3,2,2,2,2,5};
constexpr uint8_t kArgsCategory[] = {3,3,3,2,4,2,2,1,2,2,3,3,2,2,2,2,2,2,2,5};
struct ClassInfo { const char* name; const uint8_t* args; uint32_t count; };
constexpr ClassInfo kClasses[5] = {
    {},
    {"EventSystem", kArgsSystem, sizeof(kArgsSystem)},
    {"EventProject", kArgsProject, sizeof(kArgsProject)},
    {"EventGroup", kArgsGroup, sizeof(kArgsGroup)},
    {"EventCategory", kArgsCategory, sizeof(kArgsCategory)},
};

uint32_t system_call(X86Context& ctx, uint8_t* base, uint32_t method) {
    switch (method) {
        case 0: out_start(); note("inicio: %u vozes, flags %x", A(1), A(2)); return 0;                       // init
        case 1: {                                                                                            // release
            out_stop();
            osnd_system* s = g_snd;
            g_snd = nullptr;
            return osnd_release(s);
        }
        case 2: return osnd_update(g_snd);
        case 3: g_media_path = A(1) ? cstr(base, A(1)) : ""; return 0;                                       // setMediaPath
        case 4: return 0;                                                                                    // setPluginPath
        case 5: put(base, A(1), 0x00042807); return 0;                                                       // getVersion
        case 7: put(base, A(1), fake_system()); return 0;                                                    // getSystemObject
        case 9: {                                                                                            // load
            const uint32_t info = A(2);
            const uint32_t size = info && rd32(base, info) >= 16 ? rd32(base, info + 12) : 0;
            if (!A(1)) return kErrInvalidParam;
            if (!size) { note("projeto pedido por nome: %s", cstr(base, A(1))); return kErrFileNotFound; }
            return out_object(base, A(3), kProject, [&](uint32_t* h) { return osnd_load_project_memory(g_snd, base + A(1), size, h); });
        }
        case 10: { const uint32_t r = osnd_unload_all(g_snd); sweep_wrapped(base); return r; }               // unload
        case 11: return out_object(base, A(2), kProject, [&](uint32_t* h) { return osnd_get_project(g_snd, cstr(base, A(1)), h); });
        case 12: return out_object(base, A(2), kProject, [&](uint32_t* h) { return osnd_get_project_by_index(g_snd, int(A(1)), h); });
        case 13: return out_int(base, A(1), [&](int* n) { return osnd_get_num_projects(g_snd, n); });
        case 14: return out_object(base, A(2), kCategory, [&](uint32_t* h) { return osnd_get_category(g_snd, cstr(base, A(1)), h); });
        case 15: return out_object(base, A(2), kCategory, [&](uint32_t* h) { return osnd_get_category_by_index(g_snd, int(A(1)), h); });
        case 17: return out_int(base, A(1), [&](int* n) { return osnd_get_num_categories(g_snd, n); });
        case 18: {                                                                                           // getGroup "projeto/grupo"
            const std::string path = A(1) ? cstr(base, A(1)) : "";
            const size_t slash = path.find('/');
            put(base, A(3), 0);
            if (slash == std::string::npos) return kErrEventNotFound;
            osnd_project project = 0;
            if (const uint32_t r = osnd_get_project(g_snd, path.substr(0, slash).c_str(), &project)) return r;
            return out_object(base, A(3), kGroup, [&](uint32_t* h) { return osnd_project_get_group(g_snd, project, path.c_str() + slash + 1, h); });
        }
        case 19: return out_handle(base, A(3), [&](uint32_t* h) { return osnd_get_event(g_snd, cstr(base, A(1)), mode_of(A(2)), h); });
        case 20: return out_handle(base, A(3), [&](uint32_t* h) { return osnd_event_get(g_snd, A(1), mode_of(A(2)), h); });
        case 23: return out_int(base, A(1), [&](int* n) { return osnd_get_num_events(g_snd, n); });
        case 24: return 0;                                                                                   // setReverbProperties
        case 26: case 27: return kErrEventNotFound;                                                          // getReverbPreset
        case 28: put(base, A(1), 0); return 0;
        case 32: return 0;                                                                                   // set3DNumListeners
        case 33: put(base, A(1), 1); return 0;                                                               // get3DNumListeners
        case 34:                                                                                             // set3DListenerAttributes
            return A(1) ? 0 : osnd_set_listener(g_snd, vec3(base, A(2)), vec3(base, A(3)), vec3(base, A(4)), vec3(base, A(5)));
        case 35: {
            osnd_vec3 v[4] = {};
            const uint32_t r = osnd_get_listener(g_snd, &v[0], &v[1], &v[2], &v[3]);
            for (uint32_t i = 0; i < 4; ++i) if (A(2 + i)) std::memcpy(base + A(2 + i), &v[i], 12);
            return r;
        }
        case 38: {                                                                                           // preloadFSB
            Sound* s = sound_of(A(3));
            if (!s || !A(1)) return kErrInvalidParam;
            return bank_on(*s, bank_name(cstr(base, A(1))));
        }
        case 39: {                                                                                           // unloadFSB
            Sound* s = A(1) ? sound_of_bank(bank_name(cstr(base, A(1)))) : nullptr;
            if (!s) return kErrEventNotFound;
            bank_off(*s);
            return 0;
        }
    }
    return kErrUnsupported;
}
uint32_t project_call(X86Context& ctx, uint8_t* base, uint32_t method) {
    const uint32_t p = rd32(base, A(0) + 4);
    switch (method) {
        case 0: { const uint32_t r = osnd_release_project(g_snd, p); sweep_wrapped(base); return r; }
        case 1: return out_info(base, A(1), A(2), [&](int* i, const char** n) { return osnd_project_get_info(g_snd, p, i, n); });
        case 2: return out_object(base, A(3), kGroup, [&](uint32_t* h) { return osnd_project_get_group(g_snd, p, cstr(base, A(1)), h); });
        case 3: return out_object(base, A(3), kGroup, [&](uint32_t* h) { return osnd_project_get_group_by_index(g_snd, p, int(A(1)), h); });
        case 4: return out_int(base, A(1), [&](int* n) { return osnd_project_get_num_groups(g_snd, p, n); });
        case 5: return out_handle(base, A(3), [&](uint32_t* h) { return osnd_project_get_event(g_snd, p, cstr(base, A(1)), mode_of(A(2)), h); });
        case 6: return out_handle(base, A(3), [&](uint32_t* h) { return osnd_project_get_event_by_project_id(g_snd, p, A(1), mode_of(A(2)), h); });
        case 7: return out_int(base, A(1), [&](int* n) { return osnd_project_get_num_events(g_snd, p, n); });
        case 11: return osnd_project_stop_all(g_snd, p, argb(ctx, base, 1));
    }
    return kErrUnsupported;
}
uint32_t group_call(X86Context& ctx, uint8_t* base, uint32_t method) {
    const uint32_t g = rd32(base, A(0) + 4);
    switch (method) {
        case 0: return out_info(base, A(1), A(2), [&](int* i, const char** n) { return osnd_group_get_info(g_snd, g, i, n); });
        case 1: return osnd_group_load_event_data(g_snd, g);
        case 2:  // freeEventData: com um evento, libera so aquela instancia
            if (!A(1)) return osnd_group_free_event_data(g_snd, g);
            forget_event(A(1));
            end_group(A(1));
            return osnd_event_release(g_snd, A(1));
        case 3: return out_object(base, A(3), kGroup, [&](uint32_t* h) { return osnd_group_get_group(g_snd, g, cstr(base, A(1)), h); });
        case 4: return out_object(base, A(3), kGroup, [&](uint32_t* h) { return osnd_group_get_group_by_index(g_snd, g, int(A(1)), h); });
        case 5: return out_object(base, A(1), kGroup, [&](uint32_t* h) { return osnd_group_get_parent_group(g_snd, g, h); });
        case 6: return out_object(base, A(1), kProject, [&](uint32_t* h) { return osnd_group_get_parent_project(g_snd, g, h); });
        case 7: return out_int(base, A(1), [&](int* n) { return osnd_group_get_num_groups(g_snd, g, n); });
        case 8: return out_handle(base, A(3), [&](uint32_t* h) { return osnd_group_get_event(g_snd, g, cstr(base, A(1)), mode_of(A(2)), h); });
        case 9: return out_handle(base, A(3), [&](uint32_t* h) { return osnd_group_get_event_by_index(g_snd, g, int(A(1)), mode_of(A(2)), h); });
        case 10: return out_int(base, A(1), [&](int* n) { return osnd_group_get_num_events(g_snd, g, n); });
        case 11: return kErrInvalidParam;  // propriedade de grupo: os .fev do jogo nao tem nenhuma
    }
    return kErrUnsupported;
}
uint32_t category_call(X86Context& ctx, uint8_t* base, uint32_t method) {
    const uint32_t c = rd32(base, A(0) + 4);
    switch (method) {
        case 0: return out_info(base, A(1), A(2), [&](int* i, const char** n) { return osnd_category_get_info(g_snd, c, i, n); });
        case 2: return out_object(base, A(2), kCategory, [&](uint32_t* h) { return osnd_category_get_category_by_index(g_snd, c, int(A(1)), h); });
        case 3: return out_int(base, A(1), [&](int* n) { return osnd_category_get_num_categories(g_snd, c, n); });
        case 5: return out_int(base, A(1), [&](int* n) { return osnd_category_get_num_events(g_snd, c, n); });
        case 7: return osnd_category_stop_all(g_snd, c);
        case 8: return osnd_category_set_volume(g_snd, c, argf(ctx, base, 1));
        case 9: {
            float v = 1;
            const uint32_t r = osnd_category_get_volume(g_snd, c, &v);
            putf(base, A(1), v);
            return r;
        }
        case 10: return osnd_category_set_pitch(g_snd, c, argf(ctx, base, 1));
        case 12: return osnd_category_set_paused(g_snd, c, argb(ctx, base, 1));
        case 14: return osnd_category_set_mute(g_snd, c, argb(ctx, base, 1));
        case 16: put(base, A(1), fake_group()); return 0;
    }
    return kErrUnsupported;
}
void virtual_call(X86Context& ctx, uint8_t* base, uint32_t id) {
    const uint32_t cls = id >> 8, method = id & 0xFFu;
    char what[40];
    std::snprintf(what, sizeof(what), "%s.%u", kClasses[cls].name, method);
    Call call(ctx, base);
    uint32_t r = kErrInvalidHandle;
    if (g_snd) {
        r = cls == kSystem ? system_call(ctx, base, method) : cls == kProject ? project_call(ctx, base, method)
          : cls == kGroup ? group_call(ctx, base, method) : category_call(ctx, base, method);
    }
    call.finish(ctx, kClasses[cls].args[method], r, what);
}

void fmod_event_system_create(X86Context& ctx, uint8_t* base) {
    if (!g_eventsys_obj) {
        g_fake = guest_alloc(0x3000 + 16 * kMaxGroups);
        for (int cls = kSystem; cls <= kCategory; ++cls)
            g_vtables[cls] = alloc_com_vtable(base, kClasses[cls].count, virtual_call, uint32_t(cls) << 8);
        g_eventsys_obj = alloc_com_object(base, g_vtables[kSystem], 60);
    }
    uint32_t r = 0;
    if (!g_snd) {
        osnd_config cfg{};
        cfg.size = sizeof(cfg);
        cfg.io = {nullptr, file_open, file_read, file_seek, file_close};
        cfg.sample_rate = 48000;
        cfg.log = [](const char* msg) { note("%s", msg); };
        r = osnd_create(&cfg, &g_snd);
        if (r) { note("osnd_create = %u", r); g_snd = nullptr; }
    }
    put(base, arg(ctx, base, 0), r ? 0 : g_eventsys_obj);
    ret_stdcall(ctx, 1, r);
}

} // namespace

void set_audio(bool paused, int volume_percent) {
    const float v = float(std::clamp(volume_percent, 0, 100)) / 100.f;
    g_out_gain.store(v * v);  // a mesma curva dos jogos 360 e do DS3
    g_out_paused.store(paused);
}

void register_ds1_fmod_apis() {
    auto& rt = dfd::rt::Runtime::instance();
    const auto event = [&](const char* name, void (*fn)(X86Context&, uint8_t*)) { rt.register_api("fmod_event.dll", name, fn); };
    const auto ex = [&](const char* name, void (*fn)(X86Context&, uint8_t*)) { rt.register_api("fmodex.dll", name, fn); };

    event("_FMOD_EventSystem_Create@4", fmod_event_system_create);
    event("?set3DAttributes@Event@FMOD@@QAG?AW4FMOD_RESULT@@PBUFMOD_VECTOR@@00@Z", ev_3d);
    event("?getInfo@EventParameter@FMOD@@QAG?AW4FMOD_RESULT@@PAHPAPAD@Z", pa_info);
    event("?getParameterByIndex@Event@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAVEventParameter@2@@Z", ev_param_at);
    event("?getNumParameters@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", ev_num_params);
    event("?setCallback@Event@FMOD@@QAG?AW4FMOD_RESULT@@P6G?AW43@PAUFMOD_EVENT@@W4FMOD_EVENT_CALLBACKTYPE@@PAX22@Z2@Z", ev_callback);
    event("?getCategory@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVEventCategory@2@@Z", ev_category);
    event("?getPropertyByIndex@Event@FMOD@@QAG?AW4FMOD_RESULT@@HPAX_N@Z", ev_prop_at);
    event("?getProperty@Event@FMOD@@QAG?AW4FMOD_RESULT@@PBDPAX_N@Z", ev_prop);
    event("?getChannelGroup@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVChannelGroup@2@@Z", ev_channel_group);
    event("?setVolume@Event@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", ev_volume);
    event("?setPropertyByIndex@Event@FMOD@@QAG?AW4FMOD_RESULT@@HPAX_N@Z", ev_set_prop_at);
    event("?setPitch@Event@FMOD@@QAG?AW4FMOD_RESULT@@MW4FMOD_EVENT_PITCHUNITS@@@Z", ev_pitch);
    event("?getParameter@Event@FMOD@@QAG?AW4FMOD_RESULT@@PBDPAPAVEventParameter@2@@Z", ev_param);
    event("?setValue@EventParameter@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", pa_set);
    event("?getValue@EventParameter@FMOD@@QAG?AW4FMOD_RESULT@@PAM@Z", pa_get);
    event("?getInfo@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAHPAPADPAUFMOD_EVENT_INFO@@@Z", ev_info);
    event("?start@Event@FMOD@@QAG?AW4FMOD_RESULT@@XZ", ev_start);
    event("?getPaused@Event@FMOD@@QAG?AW4FMOD_RESULT@@PA_N@Z", ev_get_paused);
    event("?stop@Event@FMOD@@QAG?AW4FMOD_RESULT@@_N@Z", ev_stop);
    event("?setPaused@Event@FMOD@@QAG?AW4FMOD_RESULT@@_N@Z", ev_set_paused);
    event("?setMute@Event@FMOD@@QAG?AW4FMOD_RESULT@@_N@Z", ev_mute);
    event("?getState@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAI@Z", ev_state);
    event("?getParentGroup@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVEventGroup@2@@Z", ev_parent);

    ex("_FMOD_Debug_SetLevel@4", fmod_ok<1>);
    ex("_FMOD_Memory_Initialize@24", fmod_ok<6>);  // o osnd usa o malloc do host
    ex("?getNumChannels@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", cg_num_channels);
    ex("?getChannel@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAVChannel@2@@Z", cg_channel);
    ex("?getSoftwareFormat@System@FMOD@@QAG?AW4FMOD_RESULT@@PAHPAW4FMOD_SOUND_FORMAT@@00PAW4FMOD_DSP_RESAMPLER@@0@Z", sy_software_format);
    ex("?setSpeakerLevels@Channel@FMOD@@QAG?AW4FMOD_RESULT@@W4FMOD_SPEAKER@@PAMH@Z", fmod_ok<4>);
    ex("?release@Sound@FMOD@@QAG?AW4FMOD_RESULT@@XZ", so_release);
    ex("?getNumGroups@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", cg_num_groups);
    ex("?getInfo@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PADPAIPAH22@Z", dsp_info);
    ex("?setLevels@DSPConnection@FMOD@@QAG?AW4FMOD_RESULT@@W4FMOD_SPEAKER@@PAMH@Z", fmod_ok<4>);
    ex("?createSound@System@FMOD@@QAG?AW4FMOD_RESULT@@PBDIPAUFMOD_CREATESOUNDEXINFO@@PAPAVSound@2@@Z", sy_create_sound);
    ex("?setVolume@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", cg_volume);
    ex("?setFileSystem@System@FMOD@@QAG?AW4FMOD_RESULT@@P6G?AW43@PBDHPAIPAPAX2@ZP6G?AW43@PAX4@ZP6G?AW43@44I14@ZP6G?AW43@4I4@ZH@Z", sy_file_system);
    ex("?getDSPHead@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVDSP@2@@Z", cg_dsp_head);
    ex("?getOutput@DSP@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAV12@PAPAVDSPConnection@2@@Z", dsp_link);
    ex("?setMix@DSPConnection@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", fmod_ok<2>);
    ex("?addInput@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PAV12@PAPAVDSPConnection@2@@Z", dsp_add_input);
    ex("?getNumInputs@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", dsp_num_inputs);
    ex("?getInput@DSP@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAV12@PAPAVDSPConnection@2@@Z", dsp_link);
    ex("?setAdvancedSettings@System@FMOD@@QAG?AW4FMOD_RESULT@@PAUFMOD_ADVANCEDSETTINGS@@@Z", fmod_ok<2>);
    ex("?getDriverCaps@System@FMOD@@QAG?AW4FMOD_RESULT@@HPAIPAH1PAW4FMOD_SPEAKERMODE@@@Z", sy_driver_caps);
    ex("?setDSPBufferSize@System@FMOD@@QAG?AW4FMOD_RESULT@@IH@Z", fmod_ok<3>);
    ex("?getMasterChannelGroup@System@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVChannelGroup@2@@Z", sy_master_group);
    ex("?createChannelGroup@System@FMOD@@QAG?AW4FMOD_RESULT@@PBDPAPAVChannelGroup@2@@Z", sy_create_group);
    ex("?addGroup@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAV12@@Z", fmod_ok<2>);
    ex("?release@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@XZ", cg_release);
    ex("?getOutputHandle@System@FMOD@@QAG?AW4FMOD_RESULT@@PAPAX@Z", sy_output_handle);
    ex("?setSpeakerMode@System@FMOD@@QAG?AW4FMOD_RESULT@@W4FMOD_SPEAKERMODE@@@Z", fmod_ok<2>);
    ex("?disconnectAll@DSP@FMOD@@QAG?AW4FMOD_RESULT@@_N0@Z", dsp_disconnect_all);
    ex("?disconnectFrom@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PAV12@@Z", fmod_ok<2>);
    ex("?setStreamBufferSize@System@FMOD@@QAG?AW4FMOD_RESULT@@II@Z", fmod_ok<3>);
}

} // namespace ds1
