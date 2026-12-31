// SPDX-License-Identifier: GPL-3.0-or-later
// Bonfire: VkLayer_bonfire_mali, a Vulkan layer that lets the DS3 Recomp renderer (shadPS4 video_core)
// create its device on the Arm proprietary Mali driver (driverID 9).
//
// Copyright (C) 2026 Bonfire contributors
// This program is free software: you can redistribute it and/or modify it under the terms of the GNU General
// Public License as published by the Free Software Foundation, either version 3 of the License, or (at your
// option) any later version. This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU General Public License for more details. You should have received a copy of the GNU General Public
// License along with this program. If not, see <https://www.gnu.org/licenses/>.
//
// What it does, only on a physical device whose driverID is VK_DRIVER_ID_ARM_PROPRIETARY (everything else,
// e.g. Turnip/Adreno, is passed through untouched: the instance's dispatch is the next one's):
//  - advertises VK_KHR_push_descriptor (maxPushDescriptors 32), VK_EXT_robustness2 (nullDescriptor only) and
//    VK_EXT_vertex_attribute_divisor, in the extension list and the features/properties queries, and strips
//    them (names and feature structs) from vkCreateDevice;
//  - emulates push descriptors: the PUSH_DESCRIPTOR flag is removed from set layouts; a push allocates a set
//    from a per-command-buffer descriptor pool (pools recycled when the command buffer is begun/reset/freed),
//    writes it and binds it at the pushed set index; push templates become set templates;
//  - emulates nullDescriptor: VK_NULL_HANDLE buffers, texel buffer views and image views in descriptor writes
//    (pushed and vkUpdateDescriptorSets) and in vkCmdBindVertexBuffers(2) become small dummy resources; the
//    dummy image view's type and numeric class come from a SPIR-V reflection of the pipelines that use the
//    set layout (2D float when unknown);
//  - vertex attribute divisor: the divisor struct is dropped from pipelines (divisor 1 is the plain instance
//    rate); any other divisor is logged (approximated as 1).
//  - clip/cull distances: without shaderClipDistance/shaderCullDistance, a gl_ClipDistance/gl_CullDistance output
//    variable becomes a private one (the GPU hangs on it; the distances are dropped), BONFIRE_MALI_CLIPFIX=0 off.
//
// Two ways to load it:
//  - as an Android layer (GPU debug layers, or a loader that finds libVkLayer_bonfire_mali.so): the loader's
//    chain info (VkLayerInstanceCreateInfo / VkLayerDeviceCreateInfo) gives the next layer;
//  - as a "driver" for the DS3 runtime's direct-driver path (BB_VULKAN_DRIVER=/path/libVkLayer_bonfire_mali.so,
//    gpu/shim/vk_driver_loader.cpp): no chain info, so it sits above the system loader, dlopen("libvulkan.so").
//    This is the mode the game process (bb-probe, a native child of the app) needs: the Android loader only
//    discovers layers in an app process (GraphicsEnv layer paths) or on userdebug builds.
// Environment: BONFIRE_MALI_LAYER=0 passes everything through; =force treats any driver as Arm (tests).
// Diagnosis only: BONFIRE_MALI_TRACE=1 (pipelines, uploads), BONFIRE_MALI_SPV_DIR=<dir> (every module as given),
// BONFIRE_MALI_DUMP_DIR=<dir> (render pass attachments), BONFIRE_MALI_MARKS=1 (a GPU mark around each copy,
// clear, dispatch and pass; the last one the GPU wrote is printed at VK_ERROR_DEVICE_LOST) or =2 (also after
// each draw: passes are split), BONFIRE_MALI_BC_DECODE=0 (BC uploads dropped), BONFIRE_MALI_ROBUST=1/0,
// BONFIRE_MALI_GUARD_DIR=<dir> (set by the launcher) keeps the record of the pipelines that killed the driver;
// BONFIRE_MALI_SERIAL=0/1 (pipelines created one at a time; default 1 with the guard on);
// BONFIRE_MALI_GUARD_DIE=<id prefix> aborts inside a pipeline's creation, to test the guard.
// BONFIRE_MALI_GPUTIME=1 (GPU time per pass/dispatch/copy kind, 2 s in every 12; the order of the G-buffer
// command buffer), BONFIRE_MALI_MAX_ANISO=<n>.

#include <vulkan/vulkan.h>

#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <chrono>
#include <cmath>
#include <map>
#include <cctype>
#include <deque>
#include <vector>

#define BM_EXPORT extern "C" __attribute__((visibility("default")))

namespace {

constexpr const char* kLayerName = "VK_LAYER_BONFIRE_mali";
constexpr uint32_t kDriverIdArm = 9; // VK_DRIVER_ID_ARM_PROPRIETARY
constexpr uint32_t kMaxPushDescriptors = 32;

// sTypes written as numbers: some are newer than the NDK r29 headers (1.3.275).
constexpr uint32_t kStPushDescProps = 1000080000;      // VkPhysicalDevicePushDescriptorPropertiesKHR
constexpr uint32_t kStDivisorPropsExt = 1000190000;    // VkPhysicalDeviceVertexAttributeDivisorPropertiesEXT
constexpr uint32_t kStDivisorState = 1000190001;       // VkPipelineVertexInputDivisorStateCreateInfo
constexpr uint32_t kStDivisorFeatures = 1000190002;    // VkPhysicalDeviceVertexAttributeDivisorFeatures(EXT/KHR)
constexpr uint32_t kStDivisorPropsKhr = 1000525000;    // VkPhysicalDeviceVertexAttributeDivisorPropertiesKHR
constexpr uint32_t kStRobust2Features = 1000286000;    // VkPhysicalDeviceRobustness2FeaturesEXT
constexpr uint32_t kStRobust2Props = 1000286001;       // VkPhysicalDeviceRobustness2PropertiesEXT
constexpr uint32_t kStLoaderInstanceInfo = 47;         // VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO
constexpr uint32_t kStLoaderDeviceInfo = 48;           // VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO
constexpr uint32_t kPushDescFlag = 0x1;                // VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR
constexpr uint32_t kTemplatePush = 1;                  // VK_DESCRIPTOR_UPDATE_TEMPLATE_TYPE_PUSH_DESCRIPTORS_KHR

const VkExtensionProperties kEmulatedExtensions[] = {
    {"VK_KHR_push_descriptor", 2},
    {"VK_EXT_robustness2", 1},
    {"VK_EXT_vertex_attribute_divisor", 3},
};

// Loader chain structs: the common prefix of the Android (frameworks/native vk_layer_interface.h) and the
// desktop (vk_layer.h) definitions. function: 0 = link info, 1 = loader data callback, in both.
struct InstanceLink {
    InstanceLink* pNext;
    PFN_vkGetInstanceProcAddr pfnNextGetInstanceProcAddr;
};
struct InstanceChainInfo {
    VkStructureType sType;
    const void* pNext;
    int32_t function;
    union {
        InstanceLink* pLayerInfo;
        void* pfnSetInstanceLoaderData;
    } u;
};
struct DeviceLink {
    DeviceLink* pNext;
    PFN_vkGetInstanceProcAddr pfnNextGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr pfnNextGetDeviceProcAddr;
};
using PFN_SetDeviceLoaderData = VkResult(VKAPI_PTR*)(VkDevice, void*);
struct DeviceChainInfo {
    VkStructureType sType;
    const void* pNext;
    int32_t function;
    union {
        DeviceLink* pLayerInfo;
        PFN_SetDeviceLoaderData pfnSetDeviceLoaderData;
    } u;
};

// ---- logging ----
void Log(const char* fmt, ...) __attribute__((format(printf, 1, 2)));
void Log(const char* fmt, ...) {
    char buf[1024];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    __android_log_print(ANDROID_LOG_INFO, "BonfireMali", "%s", buf);
    std::fprintf(stderr, "BonfireMali: %s\n", buf);
    std::fflush(stderr);
}

// ---- compile guard (D2, issue #28) ----
// The Arm compiler can kill the process inside vkCreate*Pipelines and nothing can go on from there. Same idea as
// PipelineCompileGuard of the Xbox 360 games (after patches/renut/0034 and 0055 of Zandatsu, GPL-3.0): the pipeline
// being compiled is written to a file while it lasts, so what the next start finds there is what killed the driver.
//  - pipelines are created one at a time;
//  - from the 1st death on, the SPIR-V of the suspect's shaders is saved next to the record;
//  - 2 deaths: it is compiled without optimizations; 3 or more: without the fragment shader (the object vanishes, the
//    game goes on);
//  - a pipeline that compiles as given leaves the record (closing the game in the middle also leaves a mark).
uint64_t Fnv(const void* data, size_t bytes, uint64_t h = 0xCBF29CE484222325ull) {
    const auto* p = static_cast<const uint8_t*>(data);
    for (size_t i = 0; i < bytes; ++i) h = (h ^ p[i]) * 0x100000001B3ull;
    return h;
}

class CompileGuard {
public:
    static CompileGuard& Get() {
        static CompileGuard g;
        return g;
    }
    bool On() const { return !dir_.empty(); }
    // Text id of a pipeline: a hash of the state, then the hash of each shader.
    uint32_t Deaths(const std::string& id) {
        std::lock_guard l(mtx_);
        auto it = deaths_.find(id);
        return it == deaths_.end() ? 0 : it->second;
    }
    // Saves the SPIR-V when it belongs to a pipeline that killed the driver.
    void NoteModule(uint64_t hash, const uint32_t* code, size_t bytes) {
        if (!On() || suspects_.empty()) return;
        char hex[24];
        std::snprintf(hex, sizeof(hex), "%016llx", static_cast<unsigned long long>(hash));
        if (suspects_.find(hex) == std::string::npos) return;
        const std::string path = dir_ + "/" + hex + ".spv";
        if (FILE* f = std::fopen(path.c_str(), "wb")) {
            std::fwrite(code, 1, bytes, f);
            std::fclose(f);
            Log("compile guard: SPIR-V of a suspect saved: %s (%zu bytes)", path.c_str(), bytes);
        }
    }
    // Runs `create` with the record written. Returns its result.
    template <typename F>
    VkResult Run(const std::string& id, bool asGiven, F&& create) {
        std::unique_lock<std::mutex> turn(turn_, std::defer_lock);
        if (serial_) turn.lock();
        {
            std::lock_guard l(mtx_);
            live_.push_back(id);
            WriteLiveLocked();
        }
        // Test of the guard itself: dies where the driver would, on the ids that start with the value.
        static const char* die = std::getenv("BONFIRE_MALI_GUARD_DIE");
        if (die && asGiven && id.compare(0, std::strlen(die), die) == 0) abort();
        const VkResult r = create();
        std::lock_guard l(mtx_);
        live_.erase(std::find(live_.begin(), live_.end(), id));
        WriteLiveLocked();
        if (asGiven && deaths_.erase(id)) WriteDeathsLocked();
        return r;
    }

private:
    CompileGuard() {
        const char* e = std::getenv("BONFIRE_MALI_GUARD_DIR");
        if (!e || !*e) return;
        dir_ = e;
        const char* serial = std::getenv("BONFIRE_MALI_SERIAL");
        serial_ = !(serial && serial[0] == '0');
        ReadLines(dir_ + "/driver_deaths.txt", [&](const std::string& line) {
            const size_t space = line.find(' ');
            const uint32_t n = static_cast<uint32_t>(std::strtoul(line.c_str(), nullptr, 10));
            if (n && space != std::string::npos) deaths_[line.substr(space + 1)] = n;
        });
        bool died = false;
        ReadLines(dir_ + "/compiling.txt", [&](const std::string& id) {
            died = true;
            Log("compile guard: the last session ended inside the driver, compiling %s (%u)", id.c_str(), ++deaths_[id]);
        });
        if (died) WriteDeathsLocked();
        for (const auto& [id, n] : deaths_) suspects_ += id + "\n";
        live_file_ = std::fopen((dir_ + "/compiling.txt").c_str(), "wb");
        if (!live_file_) {
            Log("compile guard: cannot write in %s", dir_.c_str());
            dir_.clear();
            return;
        }
        Log("compile guard: pipelines %s, %zu suspect(s)", serial_ ? "one at a time" : "in parallel", deaths_.size());
    }
    template <typename F>
    static void ReadLines(const std::string& path, F&& each) {
        FILE* f = std::fopen(path.c_str(), "rb");
        if (!f) return;
        char buf[512];
        while (std::fgets(buf, sizeof(buf), f)) {
            std::string line(buf, std::strcspn(buf, "\r\n"));
            if (!line.empty()) each(line);
        }
        std::fclose(f);
    }
    void WriteLiveLocked() { // the dirty page survives the death of the process: no fsync
        std::string text;
        for (const auto& id : live_) text += id + "\n";
        std::rewind(live_file_);
        if (ftruncate(fileno(live_file_), 0) != 0) return;
        std::fwrite(text.data(), 1, text.size(), live_file_);
        std::fflush(live_file_);
    }
    void WriteDeathsLocked() {
        const std::string path = dir_ + "/driver_deaths.txt", tmp = path + ".tmp";
        if (deaths_.empty()) {
            std::remove(path.c_str());
            return;
        }
        FILE* f = std::fopen(tmp.c_str(), "wb");
        if (!f) return;
        for (const auto& [id, n] : deaths_) std::fprintf(f, "%u %s\n", n, id.c_str());
        if (std::fclose(f) == 0) std::rename(tmp.c_str(), path.c_str());
    }

    std::string dir_, suspects_;
    bool serial_ = true;
    std::mutex turn_, mtx_;
    std::vector<std::string> live_;
    std::map<std::string, uint32_t> deaths_;
    FILE* live_file_ = nullptr;
};

int EnvMode() { // 0 off, 1 normal, 2 force
    static const int mode = [] {
        const char* e = std::getenv("BONFIRE_MALI_LAYER");
        if (e && e[0] == '0') return 0;
        if (e && std::strcmp(e, "force") == 0) return 2;
        return 1;
    }();
    return mode;
}

inline void* Key(const void* dispatchable) { return *static_cast<void* const*>(dispatchable); }

// In-place unlink of pNext structs with restore on scope exit (the caller's structs are put back as given).
struct Unlinker {
    std::vector<std::pair<VkBaseOutStructure*, VkBaseOutStructure*>> undo;
    template <size_t N>
    void Strip(const void* head, const uint32_t (&types)[N]) {
        auto* prev = static_cast<VkBaseOutStructure*>(const_cast<void*>(head));
        while (prev && prev->pNext) {
            VkBaseOutStructure* cur = prev->pNext;
            if (std::find(std::begin(types), std::end(types), static_cast<uint32_t>(cur->sType)) != std::end(types)) {
                undo.emplace_back(prev, cur);
                prev->pNext = cur->pNext;
            } else {
                prev = cur;
            }
        }
    }
    ~Unlinker() {
        for (auto it = undo.rbegin(); it != undo.rend(); ++it) it->first->pNext = it->second;
    }
};

template <typename T>
T* FindInChain(const void* head, uint32_t type) {
    for (auto* s = static_cast<VkBaseOutStructure*>(const_cast<void*>(head)); s; s = s->pNext) {
        if (static_cast<uint32_t>(s->sType) == type) return reinterpret_cast<T*>(s);
    }
    return nullptr;
}

// ---- the system loader (proxy mode) ----
PFN_vkGetInstanceProcAddr SystemLoaderGipa() {
    static PFN_vkGetInstanceProcAddr gipa = [] {
        void* lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        auto p = lib ? reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(lib, "vkGetInstanceProcAddr")) : nullptr;
        if (!p) Log("cannot load the system Vulkan loader: %s", dlerror());
        return p;
    }();
    return gipa;
}

// ---- optional Khronos validation under the layer (proxy mode only; diagnosis) ----
// BONFIRE_MALI_VALIDATION=<path of libVkLayer_khronos_validation.so>: the layer chains it between itself and the
// system loader (a user build loads no debug layers into a native process). Messages go to logcat (VALIDATION).
struct Vvl {
    PFN_vkGetInstanceProcAddr gipa = nullptr;
};
const Vvl* ValidationLayer() {
    static const Vvl* v = []() -> const Vvl* {
        const char* path = std::getenv("BONFIRE_MALI_VALIDATION");
        if (!path || !*path) return nullptr;
        void* lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
        auto g = lib ? reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(lib, "vkGetInstanceProcAddr")) : nullptr;
        if (!g) {
            Log("validation: cannot load %s: %s", path, dlerror());
            return nullptr;
        }
        Log("validation: %s chained under the layer", path);
        static Vvl vvl;
        vvl.gipa = g;
        return &vvl;
    }();
    return v;
}
// The desktop vk_layer.h link (the validation layer's build) has a third member.
struct VvlInstanceLink {
    VvlInstanceLink* pNext;
    PFN_vkGetInstanceProcAddr pfnNextGetInstanceProcAddr;
    void* pfnNextGetPhysicalDeviceProcAddr;
};
VKAPI_ATTR VkResult VKAPI_CALL NoopSetLoaderData(void*, void*) { return VK_SUCCESS; }

const char* DumpDir();
bool Marks();
bool GpuTime();
bool DrawMarks();
struct DeviceData;
void Mark(DeviceData* d, VkCommandBuffer cb, const char* fmt, ...);

// ---- SPIR-V reflection: (set, binding) -> image dimension / numeric class ----
enum Cls : uint8_t { kFloat = 0, kUint = 1, kSint = 2, kDepth = 3, kNumCls = 4 };
struct ImgInfo {
    uint8_t dim = 1; // SPIR-V Dim: 0 1D, 1 2D, 2 3D, 3 Cube, 4 Rect, 5 Buffer
    uint8_t arrayed = 0;
    uint8_t cls = kFloat;
};
struct ReflEntry {
    uint32_t set, binding;
    ImgInfo info;
};

// Diagnosis: BONFIRE_MALI_TRACE=1 logs facts about the first pipelines (stages, topology, clip/cull use).
bool Trace() {
    static const bool on = [] {
        const char* e = std::getenv("BONFIRE_MALI_TRACE");
        return e && *e && *e != '0';
    }();
    return on;
}
enum : uint32_t { kCapClip = 1, kCapCull = 2, kCapTess = 4, kCapGeom = 8 };
uint32_t SpirvCaps(const uint32_t* code, size_t words) {
    uint32_t caps = 0;
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        if (len == 0 || i + len > words) break;
        if (op == 17 && len >= 2) { // OpCapability
            switch (code[i + 1]) {
            case 32: caps |= kCapClip; break;
            case 33: caps |= kCapCull; break;
            case 3: caps |= kCapTess; break;
            case 2: caps |= kCapGeom; break;
            }
        } else if (op != 17 && op != 11 && op != 14 && op != 15 && op != 16 && op != 10) {
            break; // past the capability/extension/memory model/entry point header
        }
        i += len;
    }
    return caps;
}

std::vector<ReflEntry> ReflectSpirv(const uint32_t* code, size_t words) {
    std::vector<ReflEntry> out;
    if (!code || words < 5 || code[0] != 0x07230203) return out;
    struct Ty {
        uint16_t op = 0;
        uint32_t a = 0, b = 0, c = 0, d = 0, e = 0;
    };
    std::unordered_map<uint32_t, Ty> types;
    std::unordered_map<uint32_t, uint32_t> setOf, bindingOf;
    std::vector<std::pair<uint32_t, uint32_t>> vars; // (id, pointer type)
    for (size_t i = 5; i < words;) {
        const uint32_t n = code[i] >> 16, op = code[i] & 0xffff;
        if (n == 0 || i + n > words) break;
        const uint32_t* w = code + i;
        switch (op) {
        case 21: if (n >= 4) types[w[1]] = {21, w[2], w[3]}; break;                 // OpTypeInt width signed
        case 22: if (n >= 3) types[w[1]] = {22, w[2]}; break;                       // OpTypeFloat
        case 25: if (n >= 9) types[w[1]] = {25, w[2], w[3], w[4], w[5], w[6]}; break; // OpTypeImage st dim depth arr ms
        case 27: if (n >= 3) types[w[1]] = {27, w[2]}; break;                       // OpTypeSampledImage
        case 28: if (n >= 4) types[w[1]] = {28, w[2]}; break;                       // OpTypeArray
        case 29: if (n >= 3) types[w[1]] = {29, w[2]}; break;                       // OpTypeRuntimeArray
        case 32: if (n >= 4) types[w[1]] = {32, w[3]}; break;                       // OpTypePointer
        case 59: if (n >= 4) vars.emplace_back(w[2], w[1]); break;                  // OpVariable
        case 71:                                                                    // OpDecorate
            if (n >= 4 && w[2] == 34) setOf[w[1]] = w[3];
            if (n >= 4 && w[2] == 33) bindingOf[w[1]] = w[3];
            break;
        default: break;
        }
        i += n;
    }
    auto get = [&](uint32_t id) -> const Ty* {
        auto it = types.find(id);
        return it == types.end() ? nullptr : &it->second;
    };
    for (auto [id, ptr] : vars) {
        auto s = setOf.find(id), b = bindingOf.find(id);
        if (s == setOf.end() || b == bindingOf.end()) continue;
        const Ty* t = get(ptr);
        if (!t || t->op != 32) continue;
        t = get(t->a);
        for (int guard = 0; t && (t->op == 28 || t->op == 29 || t->op == 27) && guard < 4; ++guard) t = get(t->a);
        if (!t || t->op != 25) continue;
        ImgInfo info;
        info.dim = static_cast<uint8_t>(t->b);
        info.arrayed = static_cast<uint8_t>(t->d);
        const Ty* st = get(t->a);
        if (t->c == 1) info.cls = kDepth;
        else if (st && st->op == 21) info.cls = st->b ? kSint : kUint;
        else info.cls = kFloat;
        out.push_back({s->second, b->second, info});
    }
    return out;
}

// ---- instance ----
struct InstanceData {
    VkInstance instance = VK_NULL_HANDLE;
    bool proxy = false;
    bool vvl = false; // validation chained under us (proxy mode)
    bool anyArm = false;
    PFN_vkGetInstanceProcAddr nextGipa = nullptr;
    PFN_vkDestroyInstance DestroyInstance = nullptr;
    PFN_vkEnumeratePhysicalDevices EnumeratePhysicalDevices = nullptr;
    PFN_vkGetPhysicalDeviceProperties2 GetProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceFeatures2 GetFeatures2 = nullptr;
    PFN_vkGetPhysicalDeviceMemoryProperties GetMemoryProperties = nullptr;
    PFN_vkEnumerateDeviceExtensionProperties EnumerateDeviceExtensionProperties = nullptr;
    PFN_vkCreateDevice CreateDevice = nullptr;
    PFN_vkGetPhysicalDeviceFeatures GetFeatures = nullptr;
    PFN_vkGetPhysicalDeviceFormatProperties GetFormatProperties = nullptr;
    PFN_vkGetPhysicalDeviceFormatProperties2 GetFormatProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceImageFormatProperties GetImageFormatProperties = nullptr;
    PFN_vkGetPhysicalDeviceImageFormatProperties2 GetImageFormatProperties2 = nullptr;
    std::unordered_map<VkPhysicalDevice, bool> arm; // physical device -> Arm proprietary driver
};

std::shared_mutex g_lock;
std::unordered_map<VkInstance, std::unique_ptr<InstanceData>> g_instances;
std::unordered_map<VkPhysicalDevice, InstanceData*> g_physdevs;

InstanceData* FindInstance(VkInstance i) {
    std::shared_lock l(g_lock);
    auto it = g_instances.find(i);
    return it == g_instances.end() ? nullptr : it->second.get();
}
InstanceData* FindPhys(VkPhysicalDevice p) {
    std::shared_lock l(g_lock);
    auto it = g_physdevs.find(p);
    return it == g_physdevs.end() ? nullptr : it->second;
}
bool IsArm(InstanceData* inst, VkPhysicalDevice p) {
    if (!inst) return false;
    std::shared_lock l(g_lock);
    auto it = inst->arm.find(p);
    return it != inst->arm.end() && it->second;
}

void ClassifyPhysicalDevices(InstanceData* inst) {
    uint32_t n = 0;
    if (inst->EnumeratePhysicalDevices(inst->instance, &n, nullptr) != VK_SUCCESS || n == 0) return;
    std::vector<VkPhysicalDevice> devs(n);
    if (inst->EnumeratePhysicalDevices(inst->instance, &n, devs.data()) < 0) return;
    devs.resize(n);
    for (VkPhysicalDevice pd : devs) {
        VkPhysicalDeviceDriverProperties drv{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES};
        VkPhysicalDeviceProperties2 p2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &drv};
        inst->GetProperties2(pd, &p2);
        const bool arm = EnvMode() == 2 || (EnvMode() == 1 && drv.driverID == kDriverIdArm);
        {
            std::unique_lock l(g_lock);
            inst->arm[pd] = arm;
            g_physdevs[pd] = inst;
        }
        inst->anyArm |= arm;
        Log("%s mode: %s, driverID %u (%s %s): %s", inst->proxy ? "proxy" : "layer", p2.properties.deviceName,
            static_cast<unsigned>(drv.driverID), drv.driverName, drv.driverInfo,
            arm ? "ACTIVE (push descriptor, nullDescriptor, divisor emulation)" : "pass-through");
    }
}

// ---- device ----
struct LayoutInfo {
    struct Binding {
        uint32_t binding, count;
        VkDescriptorType type;
        bool immutable;
    };
    bool push = false;
    std::vector<Binding> bindings;
    std::unordered_map<uint32_t, ImgInfo> images; // from reflection
};
struct TemplateInfo {
    VkPipelineBindPoint bindPoint;
    VkPipelineLayout layout;
    uint32_t set;
    VkDescriptorSetLayout dsl;
};
struct ParamChunk {
    VkBuffer buffer = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    uint8_t* map = nullptr;
};
// One vkCmdBindDescriptorSets (compute), kept to put the application's state back after a BC decode.
struct BindRec {
    VkPipelineLayout layout;
    uint32_t first;
    std::vector<VkDescriptorSet> sets;
    std::vector<uint32_t> dynamic;
    uint64_t seq;
};
struct DumpJob {
    VkBuffer buf;
    VkDeviceMemory mem;
    uint32_t w, h;
    VkFormat fmt;
    uint32_t pass, att;
};
struct ImgRec {
    VkFormat format;
    VkExtent3D extent;
    VkImageUsageFlags usage;
};
struct ViewRec {
    VkImage image;
    VkFormat format;
    uint32_t mip, layer;
};
struct PassCopy;
struct TsSpan {
    std::string label;
    uint32_t begin, end;
};
struct CbState {
    VkCommandPool cmdPool = VK_NULL_HANDLE;
    // GPU marks with BONFIRE_MALI_MARKS=2
    std::shared_ptr<PassCopy> pass;
    VkPipeline graphicsPipeline = VK_NULL_HANDLE;
    VkBuffer indexBuffer = VK_NULL_HANDLE;
    VkDeviceSize indexOffset = 0;
    int indexType = 0;
    // GPU time (BONFIRE_MALI_GPUTIME=1)
    VkQueryPool tsPool = VK_NULL_HANDLE;
    uint32_t tsUsed = 0;
    std::vector<TsSpan> spans;
    // pass dump (BONFIRE_MALI_DUMP_DIR)
    bool dumping = false, passSuspends = false, markSuspends = false;
    std::vector<std::pair<VkImageView, VkImageLayout>> passViews;
    std::vector<std::pair<VkImageView, VkImageLayout>> passSampled; // dumped too, as attachments 8+
    std::vector<DumpJob> jobs;
    std::vector<VkDescriptorPool> pools;
    std::vector<ParamChunk> params;
    uint32_t paramUsed = 0;
    VkPipeline computePipeline = VK_NULL_HANDLE;
    std::vector<std::shared_ptr<BindRec>> computeSets; // by set index
    uint64_t seq = 0;
};
struct BcImage {
    uint8_t kind;
    VkFormat bcFormat, subst;
    VkImageType type;
    uint32_t mips, layers;
    std::vector<VkImageView> storageViews; // by mip, made on first upload
};

struct DeviceData {
    VkDevice device = VK_NULL_HANDLE;
    InstanceData* inst = nullptr;
    bool active = false;
    PFN_vkGetDeviceProcAddr nextGdpa = nullptr;
    PFN_SetDeviceLoaderData setLoaderData = nullptr;
#define BM_DEVICE_FUNCS(X)                                                                                            \
    X(DestroyDevice) X(GetDeviceQueue) X(CreateDescriptorSetLayout) X(DestroyDescriptorSetLayout)                     \
    X(CreatePipelineLayout) X(DestroyPipelineLayout) X(CreateDescriptorPool) X(DestroyDescriptorPool)                 \
    X(ResetDescriptorPool) X(AllocateDescriptorSets) X(FreeDescriptorSets) X(UpdateDescriptorSets)                    \
    X(CreateDescriptorUpdateTemplate) X(DestroyDescriptorUpdateTemplate) X(UpdateDescriptorSetWithTemplate)           \
    X(CmdBindDescriptorSets) X(CmdBindVertexBuffers) X(CmdBindVertexBuffers2) X(CreateShaderModule)                  \
    X(DestroyShaderModule) X(CreateGraphicsPipelines) X(CreateComputePipelines) X(AllocateCommandBuffers)            \
    X(FreeCommandBuffers) X(BeginCommandBuffer) X(ResetCommandBuffer) X(ResetCommandPool) X(DestroyCommandPool)       \
    X(CreateCommandPool) X(EndCommandBuffer) X(QueueSubmit) X(CreateFence) X(WaitForFences) X(DestroyFence)          \
    X(CmdPipelineBarrier) X(CmdFillBuffer) X(CreateBuffer) X(DestroyBuffer) X(CreateBufferView) X(DestroyBufferView) \
    X(CreateImage) X(DestroyImage) X(CreateImageView) X(DestroyImageView) X(CreateSampler) X(DestroySampler)         \
    X(GetBufferMemoryRequirements) X(GetImageMemoryRequirements) X(AllocateMemory) X(FreeMemory) X(BindBufferMemory) \
    X(BindImageMemory) X(MapMemory) X(CmdBindPipeline) X(CmdDispatch) X(CmdCopyBufferToImage) X(CmdCopyImage)         \
    X(CmdCopyImageToBuffer) X(DestroyPipeline) X(QueueWaitIdle) X(UnmapMemory) X(CmdCopyBuffer) X(CmdClearColorImage)    \
    X(CmdClearDepthStencilImage) X(CmdUpdateBuffer) X(CmdBlitImage) X(CmdDispatchIndirect) X(CmdDraw) X(CmdDrawIndexed) \
    X(CmdDrawIndirect) X(CmdDrawIndexedIndirect) X(CmdBindIndexBuffer) X(CreateQueryPool) X(DestroyQueryPool)      \
    X(CmdResetQueryPool) X(CmdWriteTimestamp) X(GetQueryPoolResults)
#define BM_MEMBER(name) PFN_vk##name name = nullptr;
    BM_DEVICE_FUNCS(BM_MEMBER)
#undef BM_MEMBER
    PFN_vkCmdBindVertexBuffers2 CmdBindVertexBuffers2EXT = nullptr;
    PFN_vkCreateDescriptorUpdateTemplate CreateDescriptorUpdateTemplateKHR = nullptr;
    PFN_vkCmdCopyBufferToImage2 CmdCopyBufferToImage2 = nullptr;
    PFN_vkCmdCopyBufferToImage2 CmdCopyBufferToImage2KHR = nullptr;
    VkPhysicalDevice physical = VK_NULL_HANDLE;

    std::mutex mtx;
    std::unordered_map<VkDescriptorSetLayout, LayoutInfo> layouts;
    std::unordered_map<VkPipelineLayout, std::vector<VkDescriptorSetLayout>> pipelineLayouts;
    std::unordered_map<VkShaderModule, std::vector<ReflEntry>> modules;
    std::unordered_map<VkShaderModule, uint32_t> moduleCaps; // SpirvCaps bits
    std::unordered_map<VkShaderModule, uint64_t> moduleHash; // of the code as given (compile guard)
    // pass dump (BONFIRE_MALI_DUMP_DIR only)
    std::unordered_map<VkImage, ImgRec> imgRecs;
    std::unordered_map<VkImageView, ViewRec> viewRecs;
    int dumpLeft = 0;
    uint32_t dumpPass = 0;
    std::atomic<uint32_t> dumpSeq{0};
    PFN_vkCmdBeginRendering CmdBeginRendering = nullptr, CmdBeginRenderingKHR = nullptr;
    PFN_vkCmdEndRendering CmdEndRendering = nullptr, CmdEndRenderingKHR = nullptr;
    PFN_vkQueueSubmit2 QueueSubmit2 = nullptr, QueueSubmit2KHR = nullptr;
    PFN_vkCmdCopyBuffer2 CmdCopyBuffer2 = nullptr, CmdCopyBuffer2KHR = nullptr;
    PFN_vkCmdCopyImage2 CmdCopyImage2 = nullptr, CmdCopyImage2KHR = nullptr;
    PFN_vkCmdCopyImageToBuffer2 CmdCopyImageToBuffer2 = nullptr, CmdCopyImageToBuffer2KHR = nullptr;
    // GPU marks (BONFIRE_MALI_MARKS=1 only)
    VkBuffer markBuf = VK_NULL_HANDLE;
    VkDeviceMemory markMem = VK_NULL_HANDLE;
    volatile uint32_t* markPtr = nullptr;
    std::mutex markMtx;
    uint32_t markSeq = 0;
    std::vector<std::string> markText;
    std::atomic<bool> markReported{false};
    std::mutex tsMtx;
    std::map<std::string, std::pair<double, uint64_t>> tsAgg;
    double tsWindowStart = 0, tsWindowEnd = 0, tsPeriodNs = 1;
    std::vector<TsSpan> tsBiggest;
    double tsBiggestMs = 0;
    std::unordered_map<VkPipeline, std::string> pipelineDesc;
    PFN_vkCmdDrawIndirectCount CmdDrawIndirectCount = nullptr, CmdDrawIndirectCountKHR = nullptr;
    PFN_vkCmdDrawIndexedIndirectCount CmdDrawIndexedIndirectCount = nullptr, CmdDrawIndexedIndirectCountKHR = nullptr;
    std::atomic<uint32_t> pipelinesMade{0}, pipelinesFailed{0}, pipelinesTraced{0};
    std::atomic<uint32_t> ioFixed{0}, copiesTraced{0};
    std::unordered_map<VkDescriptorSet, VkDescriptorSetLayout> sets;
    std::unordered_map<VkDescriptorPool, std::vector<VkDescriptorSet>> poolSets;
    std::unordered_map<VkDescriptorUpdateTemplate, TemplateInfo> pushTemplates;
    std::unordered_map<VkCommandBuffer, CbState> cbs;
    std::vector<VkDescriptorPool> freePools;
    uint32_t poolsCreated = 0;
    std::vector<ParamChunk> freeParams;
    std::unordered_map<VkImage, BcImage> bcImages;
    // BC decode pipelines (made on the first BC upload)
    std::mutex decodeMtx;
    bool decodeReady = false, decodeFailed = false;
    VkDescriptorSetLayout decodeDsl = VK_NULL_HANDLE;
    VkPipelineLayout decodePl = VK_NULL_HANDLE;
    VkPipeline decodePipes[16] = {};
    VkShaderModule decodeModules[8] = {};
    std::atomic<uint64_t> bcCreated{0}, bcUploads{0}, bcRegions{0}, bcSkipped{0}, bcOtherViews{0};
    std::atomic<bool> warnedBcCopy{false}, warnedBcDownload{false}, warnedBcView{false}, warnedBc3d{false},
        warnedBcSnorm{false};

    // dummies
    VkDeviceMemory dummyMem[16] = {};
    uint32_t dummyMemCount = 0;
    VkBuffer dummyBuffer = VK_NULL_HANDLE;
    VkBufferView dummyTexel[3] = {}; // float, uint, sint
    VkImage dummyImages[kNumCls][3] = {}; // 1D, 2D (6 layers, cube compatible), 3D
    VkImageView dummyViews[kNumCls][7] = {}; // by VkImageViewType
    VkSampler dummySampler = VK_NULL_HANDLE;

    std::atomic<uint64_t> pushes{0}, templatePushes{0}, nullPatched{0}, nullVertex{0}, unwrittenFilled{0};
    std::atomic<uint64_t> divisorOther{0};
    std::atomic<bool> warnedInlineIo{false}, warnedBcRange{false};
    bool clipDistanceOk = true, cullDistanceOk = true;
    std::atomic<uint32_t> clipDropped{0};
    VkDeviceSize maxSsboRange = 1u << 27;
    uint32_t maxTexelElements = 1u << 27;
    std::atomic<uint32_t> bigTexelViews{0};
    std::atomic<bool> warnedDivisor{false}, warnedTemplateNull{false}, warnedPushAlloc{false};
};

std::unordered_map<void*, std::unique_ptr<DeviceData>> g_devices;
DeviceData* g_lastDevice = nullptr; // fast path: one device
void* g_lastKey = nullptr;

DeviceData* FindDevice(const void* dispatchable) {
    void* k = Key(dispatchable);
    std::shared_lock l(g_lock);
    if (k == g_lastKey && g_lastDevice) return g_lastDevice;
    auto it = g_devices.find(k);
    return it == g_devices.end() ? nullptr : it->second.get();
}

// ---- dummy resources ----
uint32_t PickMemoryType(DeviceData* d, VkPhysicalDevice pd, uint32_t bits, VkMemoryPropertyFlags want) {
    VkPhysicalDeviceMemoryProperties mp;
    d->inst->GetMemoryProperties(pd, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i)
        if ((bits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & want) == want) return i;
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i)
        if (bits & (1u << i)) return i;
    return 0;
}

VkDeviceMemory AllocFor(DeviceData* d, VkPhysicalDevice pd, const VkMemoryRequirements& req, VkMemoryPropertyFlags want) {
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, req.size,
                            PickMemoryType(d, pd, req.memoryTypeBits, want)};
    VkDeviceMemory mem = VK_NULL_HANDLE;
    if (d->AllocateMemory(d->device, &ai, nullptr, &mem) != VK_SUCCESS) return VK_NULL_HANDLE;
    if (d->dummyMemCount < 16) d->dummyMem[d->dummyMemCount++] = mem;
    return mem;
}

constexpr VkDeviceSize kDummyBufferSize = 64 * 1024;

bool CreateDummies(DeviceData* d, VkPhysicalDevice pd, uint32_t queueFamily) {
    VkDevice dev = d->device;
    VkBufferCreateInfo bi{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bi.size = kDummyBufferSize;
    bi.usage = VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT |
               VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT |
               VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT | VK_BUFFER_USAGE_STORAGE_TEXEL_BUFFER_BIT |
               VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT;
    if (d->CreateBuffer(dev, &bi, nullptr, &d->dummyBuffer) != VK_SUCCESS) return false;
    VkMemoryRequirements req;
    d->GetBufferMemoryRequirements(dev, d->dummyBuffer, &req);
    VkDeviceMemory bmem = AllocFor(d, pd, req, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT | VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
    if (!bmem || d->BindBufferMemory(dev, d->dummyBuffer, bmem, 0) != VK_SUCCESS) return false;

    const VkFormat texelFormats[3] = {VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32_UINT, VK_FORMAT_R32_SINT};
    for (int i = 0; i < 3; ++i) {
        VkBufferViewCreateInfo vi{VK_STRUCTURE_TYPE_BUFFER_VIEW_CREATE_INFO, nullptr, 0, d->dummyBuffer,
                                  texelFormats[i], 0, VK_WHOLE_SIZE};
        if (d->CreateBufferView(dev, &vi, nullptr, &d->dummyTexel[i]) != VK_SUCCESS) d->dummyTexel[i] = VK_NULL_HANDLE;
    }

    const VkFormat formats[kNumCls] = {VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_UINT, VK_FORMAT_R8G8B8A8_SINT,
                                       VK_FORMAT_D32_SFLOAT};
    std::vector<VkImageMemoryBarrier> barriers;
    for (int c = 0; c < kNumCls; ++c) {
        const bool depth = c == kDepth;
        for (int k = 0; k < 3; ++k) {
            if (depth && k != 1) continue; // depth: 2D/array/cube only
            VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
            ii.imageType = k == 0 ? VK_IMAGE_TYPE_1D : k == 1 ? VK_IMAGE_TYPE_2D : VK_IMAGE_TYPE_3D;
            ii.flags = k == 1 ? VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT : 0;
            ii.format = formats[c];
            ii.extent = {1, 1, 1};
            ii.mipLevels = 1;
            ii.arrayLayers = k == 1 ? 6 : 1;
            ii.samples = VK_SAMPLE_COUNT_1_BIT;
            ii.tiling = VK_IMAGE_TILING_OPTIMAL;
            ii.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |
                       (depth ? 0 : VK_IMAGE_USAGE_STORAGE_BIT);
            ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            VkImage img = VK_NULL_HANDLE;
            if (d->CreateImage(dev, &ii, nullptr, &img) != VK_SUCCESS) {
                Log("dummy image (class %d, type %d) failed", c, k);
                continue;
            }
            d->GetImageMemoryRequirements(dev, img, &req);
            VkDeviceMemory mem = AllocFor(d, pd, req, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            if (!mem || d->BindImageMemory(dev, img, mem, 0) != VK_SUCCESS) {
                d->DestroyImage(dev, img, nullptr);
                continue;
            }
            d->dummyImages[c][k] = img;
            const VkImageAspectFlags aspect = depth ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
            VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
            b.srcAccessMask = 0;
            b.dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT;
            b.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
            b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
            b.image = img;
            b.subresourceRange = {aspect, 0, 1, 0, ii.arrayLayers};
            barriers.push_back(b);
            auto view = [&](VkImageViewType type, uint32_t layers) {
                VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
                vi.image = img;
                vi.viewType = type;
                vi.format = formats[c];
                vi.subresourceRange = {aspect, 0, 1, 0, layers};
                if (d->CreateImageView(dev, &vi, nullptr, &d->dummyViews[c][type]) != VK_SUCCESS)
                    d->dummyViews[c][type] = VK_NULL_HANDLE;
            };
            if (k == 0) {
                view(VK_IMAGE_VIEW_TYPE_1D, 1);
                view(VK_IMAGE_VIEW_TYPE_1D_ARRAY, 1);
            } else if (k == 1) {
                view(VK_IMAGE_VIEW_TYPE_2D, 1);
                view(VK_IMAGE_VIEW_TYPE_2D_ARRAY, 1);
                view(VK_IMAGE_VIEW_TYPE_CUBE, 6);
                view(VK_IMAGE_VIEW_TYPE_CUBE_ARRAY, 6);
            } else {
                view(VK_IMAGE_VIEW_TYPE_3D, 1);
            }
        }
    }
    VkSamplerCreateInfo si{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    si.magFilter = si.minFilter = VK_FILTER_NEAREST;
    si.addressModeU = si.addressModeV = si.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    si.maxLod = 0.0f;
    d->CreateSampler(dev, &si, nullptr, &d->dummySampler);

    // One submit: zero the buffer and move the images to GENERAL.
    VkCommandPoolCreateInfo pci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, nullptr, 0, queueFamily};
    VkCommandPool pool = VK_NULL_HANDLE;
    if (d->CreateCommandPool(dev, &pci, nullptr, &pool) != VK_SUCCESS) return false;
    VkCommandBufferAllocateInfo cai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, nullptr, pool,
                                    VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
    VkCommandBuffer cb = VK_NULL_HANDLE;
    VkQueue queue = VK_NULL_HANDLE;
    bool ok = d->AllocateCommandBuffers(dev, &cai, &cb) == VK_SUCCESS;
    if (ok) {
        d->GetDeviceQueue(dev, queueFamily, 0, &queue);
        if (d->setLoaderData) { // layer mode: objects made below the loader need its dispatch word
            d->setLoaderData(dev, cb);
            d->setLoaderData(dev, queue);
        }
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, nullptr,
                                       VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
        d->BeginCommandBuffer(cb, &begin);
        d->CmdFillBuffer(cb, d->dummyBuffer, 0, VK_WHOLE_SIZE, 0);
        VkBufferMemoryBarrier bb{VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER};
        bb.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        bb.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT;
        bb.srcQueueFamilyIndex = bb.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        bb.buffer = d->dummyBuffer;
        bb.size = VK_WHOLE_SIZE;
        d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT,
                              VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 1, &bb,
                              static_cast<uint32_t>(barriers.size()), barriers.data());
        d->EndCommandBuffer(cb);
        VkFenceCreateInfo fci{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        VkFence fence = VK_NULL_HANDLE;
        d->CreateFence(dev, &fci, nullptr, &fence);
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submit.commandBufferCount = 1;
        submit.pCommandBuffers = &cb;
        ok = d->QueueSubmit(queue, 1, &submit, fence) == VK_SUCCESS &&
             d->WaitForFences(dev, 1, &fence, VK_TRUE, 5'000'000'000ull) == VK_SUCCESS;
        d->DestroyFence(dev, fence, nullptr);
    }
    d->DestroyCommandPool(dev, pool, nullptr);
    Log("dummy resources %s (buffer %llu B, %zu images, queue family %u)", ok ? "ready" : "INIT FAILED",
        static_cast<unsigned long long>(kDummyBufferSize), barriers.size(), queueFamily);
    return ok;
}

void DestroyDummies(DeviceData* d) {
    VkDevice dev = d->device;
    for (auto& row : d->dummyViews)
        for (VkImageView v : row)
            if (v) d->DestroyImageView(dev, v, nullptr);
    for (auto& row : d->dummyImages)
        for (VkImage i : row)
            if (i) d->DestroyImage(dev, i, nullptr);
    for (VkBufferView v : d->dummyTexel)
        if (v) d->DestroyBufferView(dev, v, nullptr);
    if (d->dummyBuffer) d->DestroyBuffer(dev, d->dummyBuffer, nullptr);
    if (d->dummySampler) d->DestroySampler(dev, d->dummySampler, nullptr);
    for (uint32_t i = 0; i < d->dummyMemCount; ++i) d->FreeMemory(dev, d->dummyMem[i], nullptr);
}

VkImageViewType ViewTypeFor(const ImgInfo& info) {
    switch (info.dim) {
    case 0: return info.arrayed ? VK_IMAGE_VIEW_TYPE_1D_ARRAY : VK_IMAGE_VIEW_TYPE_1D;
    case 2: return VK_IMAGE_VIEW_TYPE_3D;
    case 3: return info.arrayed ? VK_IMAGE_VIEW_TYPE_CUBE_ARRAY : VK_IMAGE_VIEW_TYPE_CUBE;
    default: return info.arrayed ? VK_IMAGE_VIEW_TYPE_2D_ARRAY : VK_IMAGE_VIEW_TYPE_2D;
    }
}

VkImageView DummyView(DeviceData* d, const ImgInfo& info, bool storage) {
    uint8_t cls = info.cls;
    if (cls == kDepth && storage) cls = kFloat;
    VkImageView v = d->dummyViews[cls][ViewTypeFor(info)];
    if (!v) v = d->dummyViews[cls == kDepth ? kFloat : cls][ViewTypeFor(info)];
    if (!v) v = d->dummyViews[kFloat][VK_IMAGE_VIEW_TYPE_2D];
    return v;
}

VkBufferView DummyTexel(DeviceData* d, const ImgInfo& info) {
    const int i = info.cls == kUint ? 1 : info.cls == kSint ? 2 : 0;
    return d->dummyTexel[i] ? d->dummyTexel[i] : d->dummyTexel[0];
}

bool IsImageType(VkDescriptorType t) {
    return t == VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE || t == VK_DESCRIPTOR_TYPE_STORAGE_IMAGE ||
           t == VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER || t == VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT;
}
bool IsBufferType(VkDescriptorType t) {
    return t == VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER || t == VK_DESCRIPTOR_TYPE_STORAGE_BUFFER ||
           t == VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC || t == VK_DESCRIPTOR_TYPE_STORAGE_BUFFER_DYNAMIC;
}
bool IsTexelType(VkDescriptorType t) {
    return t == VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER || t == VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER;
}

bool WriteHasNull(const VkWriteDescriptorSet& w) {
    for (uint32_t i = 0; i < w.descriptorCount; ++i) {
        if (IsImageType(w.descriptorType) && w.pImageInfo && w.pImageInfo[i].imageView == VK_NULL_HANDLE &&
            w.descriptorType != VK_DESCRIPTOR_TYPE_SAMPLER)
            return true;
        if (IsBufferType(w.descriptorType) && w.pBufferInfo && w.pBufferInfo[i].buffer == VK_NULL_HANDLE) return true;
        if (IsTexelType(w.descriptorType) && w.pTexelBufferView && w.pTexelBufferView[i] == VK_NULL_HANDLE) return true;
    }
    return false;
}

// Storage for patched arrays, alive for one call.
struct Scratch {
    std::deque<std::vector<VkDescriptorImageInfo>> images;
    std::deque<std::vector<VkDescriptorBufferInfo>> buffers;
    std::deque<std::vector<VkBufferView>> texels;
};

ImgInfo LookupImage(const LayoutInfo* li, uint32_t binding) {
    if (li) {
        auto it = li->images.find(binding);
        if (it != li->images.end()) return it->second;
    }
    return ImgInfo{};
}

// Replaces null handles in w (in place: w's arrays are re-pointed to scratch copies).
void PatchWrite(DeviceData* d, VkWriteDescriptorSet& w, const LayoutInfo* li, Scratch& s) {
    if (!WriteHasNull(w)) return;
    const ImgInfo info = LookupImage(li, w.dstBinding);
    if (IsImageType(w.descriptorType) && w.pImageInfo) {
        auto& v = s.images.emplace_back(w.pImageInfo, w.pImageInfo + w.descriptorCount);
        for (auto& ii : v) {
            if (ii.imageView == VK_NULL_HANDLE) {
                ii.imageView = DummyView(d, info, w.descriptorType == VK_DESCRIPTOR_TYPE_STORAGE_IMAGE);
                ii.imageLayout = VK_IMAGE_LAYOUT_GENERAL;
                if (w.descriptorType == VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER && ii.sampler == VK_NULL_HANDLE)
                    ii.sampler = d->dummySampler;
                d->nullPatched.fetch_add(1, std::memory_order_relaxed);
            }
        }
        w.pImageInfo = v.data();
    } else if (IsBufferType(w.descriptorType) && w.pBufferInfo) {
        auto& v = s.buffers.emplace_back(w.pBufferInfo, w.pBufferInfo + w.descriptorCount);
        for (auto& bi : v) {
            if (bi.buffer == VK_NULL_HANDLE) {
                bi = {d->dummyBuffer, 0, VK_WHOLE_SIZE};
                d->nullPatched.fetch_add(1, std::memory_order_relaxed);
            }
        }
        w.pBufferInfo = v.data();
    } else if (IsTexelType(w.descriptorType) && w.pTexelBufferView) {
        auto& v = s.texels.emplace_back(w.pTexelBufferView, w.pTexelBufferView + w.descriptorCount);
        for (auto& tv : v) {
            if (tv == VK_NULL_HANDLE) {
                tv = DummyTexel(d, info);
                d->nullPatched.fetch_add(1, std::memory_order_relaxed);
            }
        }
        w.pTexelBufferView = v.data();
    }
}

// Dummy writes for the bindings a push leaves unwritten (a fresh set's descriptors are undefined).
void FillUnwritten(DeviceData* d, VkDescriptorSet set, const LayoutInfo* li, std::vector<VkWriteDescriptorSet>& writes,
                   Scratch& s) {
    if (!li) return;
    const size_t given = writes.size();
    for (const auto& b : li->bindings) {
        if (b.count == 0) continue;
        bool written = false;
        for (size_t i = 0; i < given && !written; ++i) written = writes[i].dstBinding == b.binding;
        if (written) continue;
        VkWriteDescriptorSet w{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        w.dstSet = set;
        w.dstBinding = b.binding;
        w.descriptorCount = b.count;
        w.descriptorType = b.type;
        const ImgInfo info = LookupImage(li, b.binding);
        if (b.type == VK_DESCRIPTOR_TYPE_SAMPLER) {
            if (b.immutable) continue;
            auto& v = s.images.emplace_back(b.count, VkDescriptorImageInfo{d->dummySampler, VK_NULL_HANDLE,
                                                                           VK_IMAGE_LAYOUT_UNDEFINED});
            w.pImageInfo = v.data();
        } else if (IsImageType(b.type)) {
            if (b.type == VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT) continue;
            auto& v = s.images.emplace_back(
                b.count, VkDescriptorImageInfo{b.immutable ? VK_NULL_HANDLE : d->dummySampler,
                                               DummyView(d, info, b.type == VK_DESCRIPTOR_TYPE_STORAGE_IMAGE),
                                               VK_IMAGE_LAYOUT_GENERAL});
            if (b.type != VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                for (auto& ii : v) ii.sampler = VK_NULL_HANDLE;
            w.pImageInfo = v.data();
        } else if (IsBufferType(b.type)) {
            auto& v = s.buffers.emplace_back(b.count, VkDescriptorBufferInfo{d->dummyBuffer, 0, VK_WHOLE_SIZE});
            w.pBufferInfo = v.data();
        } else if (IsTexelType(b.type)) {
            auto& v = s.texels.emplace_back(b.count, DummyTexel(d, info));
            w.pTexelBufferView = v.data();
        } else {
            continue; // inline uniform blocks, acceleration structures: left alone
        }
        writes.push_back(w);
        d->unwrittenFilled.fetch_add(1, std::memory_order_relaxed);
    }
}

// ---- descriptor pools for pushes ----
VkDescriptorPool TakePool(DeviceData* d) {
    {
        std::lock_guard l(d->mtx);
        if (!d->freePools.empty()) {
            VkDescriptorPool p = d->freePools.back();
            d->freePools.pop_back();
            return p;
        }
    }
    VkDescriptorPoolSize sizes[11];
    for (uint32_t t = 0; t < 11; ++t) sizes[t] = {static_cast<VkDescriptorType>(t), 4096};
    VkDescriptorPoolCreateInfo ci{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    ci.maxSets = 512;
    ci.poolSizeCount = 11;
    ci.pPoolSizes = sizes;
    VkDescriptorPool pool = VK_NULL_HANDLE;
    if (d->CreateDescriptorPool(d->device, &ci, nullptr, &pool) != VK_SUCCESS) return VK_NULL_HANDLE;
    uint32_t n;
    {
        std::lock_guard l(d->mtx);
        n = ++d->poolsCreated;
    }
    if (n == 1 || (n & (n - 1)) == 0) Log("push emulation: %u descriptor pools (512 sets each)", n);
    return pool;
}

// Caller holds d->mtx.
void RecycleLocked(DeviceData* d, CbState& st) {
    for (VkDescriptorPool p : st.pools) {
        d->ResetDescriptorPool(d->device, p, 0);
        d->freePools.push_back(p);
    }
    st.pools.clear();
    for (const ParamChunk& c : st.params) d->freeParams.push_back(c);
    st.params.clear();
    st.paramUsed = 0;
    st.computePipeline = VK_NULL_HANDLE;
    st.computeSets.clear();
}

VkDescriptorSet AllocatePushSet(DeviceData* d, VkCommandBuffer cb, VkDescriptorSetLayout dsl) {
    VkDescriptorPool pool = VK_NULL_HANDLE;
    {
        std::lock_guard l(d->mtx);
        auto& st = d->cbs[cb];
        if (!st.pools.empty()) pool = st.pools.back();
    }
    for (int attempt = 0; attempt < 2; ++attempt) {
        if (pool) {
            VkDescriptorSetAllocateInfo ai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, nullptr, pool, 1, &dsl};
            VkDescriptorSet set = VK_NULL_HANDLE;
            const VkResult r = d->AllocateDescriptorSets(d->device, &ai, &set);
            if (r == VK_SUCCESS) return set;
        }
        pool = TakePool(d);
        if (!pool) break;
        std::lock_guard l(d->mtx);
        d->cbs[cb].pools.push_back(pool);
    }
    if (!d->warnedPushAlloc.exchange(true)) Log("push emulation: descriptor set allocation FAILED");
    return VK_NULL_HANDLE;
}

// ---------------------------------------------------------------------------------------------------------------
// BC emulation: the Arm driver has no BC formats. BC images are made in an uncompressed format (RGBA8 for
// BC1/2/3/7, R8 for BC4, RG8 for BC5, RGBA16F for BC6H) and every vkCmdCopyBufferToImage into one becomes a
// compute decode (Granite's decoders, MIT) from the copy's source buffer straight into the image.

enum BcKind : uint8_t { kBcNone, kBc1Rgb, kBc1Rgba, kBc2, kBc3, kBc4, kBc5, kBc6U, kBc6S, kBc7, kBcKinds };

const uint32_t kSpvS3tc[] = {
#include "s3tc.spv.inc"
};
const uint32_t kSpvRgtcR8[] = {
#include "rgtc_r8.spv.inc"
};
const uint32_t kSpvRgtcRg8[] = {
#include "rgtc_rg8.spv.inc"
};
const uint32_t kSpvBc6[] = {
#include "bc6.spv.inc"
};
const uint32_t kSpvBc7[] = {
#include "bc7.spv.inc"
};

bool IsBcFormat(VkFormat f) { return f >= VK_FORMAT_BC1_RGB_UNORM_BLOCK && f <= VK_FORMAT_BC7_SRGB_BLOCK; }

BcKind KindOf(VkFormat f) {
    switch (f) {
    case VK_FORMAT_BC1_RGB_UNORM_BLOCK: case VK_FORMAT_BC1_RGB_SRGB_BLOCK: return kBc1Rgb;
    case VK_FORMAT_BC1_RGBA_UNORM_BLOCK: case VK_FORMAT_BC1_RGBA_SRGB_BLOCK: return kBc1Rgba;
    case VK_FORMAT_BC2_UNORM_BLOCK: case VK_FORMAT_BC2_SRGB_BLOCK: return kBc2;
    case VK_FORMAT_BC3_UNORM_BLOCK: case VK_FORMAT_BC3_SRGB_BLOCK: return kBc3;
    case VK_FORMAT_BC4_UNORM_BLOCK: case VK_FORMAT_BC4_SNORM_BLOCK: return kBc4;
    case VK_FORMAT_BC5_UNORM_BLOCK: case VK_FORMAT_BC5_SNORM_BLOCK: return kBc5;
    case VK_FORMAT_BC6H_UFLOAT_BLOCK: return kBc6U;
    case VK_FORMAT_BC6H_SFLOAT_BLOCK: return kBc6S;
    case VK_FORMAT_BC7_UNORM_BLOCK: case VK_FORMAT_BC7_SRGB_BLOCK: return kBc7;
    default: return kBcNone;
    }
}

VkFormat Substitute(VkFormat f) {
    switch (f) {
    case VK_FORMAT_BC1_RGB_UNORM_BLOCK: case VK_FORMAT_BC1_RGBA_UNORM_BLOCK: case VK_FORMAT_BC2_UNORM_BLOCK:
    case VK_FORMAT_BC3_UNORM_BLOCK: case VK_FORMAT_BC7_UNORM_BLOCK: return VK_FORMAT_R8G8B8A8_UNORM;
    case VK_FORMAT_BC1_RGB_SRGB_BLOCK: case VK_FORMAT_BC1_RGBA_SRGB_BLOCK: case VK_FORMAT_BC2_SRGB_BLOCK:
    case VK_FORMAT_BC3_SRGB_BLOCK: case VK_FORMAT_BC7_SRGB_BLOCK: return VK_FORMAT_R8G8B8A8_SRGB;
    case VK_FORMAT_BC4_UNORM_BLOCK: return VK_FORMAT_R8_UNORM;
    case VK_FORMAT_BC4_SNORM_BLOCK: return VK_FORMAT_R8_SNORM;
    case VK_FORMAT_BC5_UNORM_BLOCK: return VK_FORMAT_R8G8_UNORM;
    case VK_FORMAT_BC5_SNORM_BLOCK: return VK_FORMAT_R8G8_SNORM;
    case VK_FORMAT_BC6H_UFLOAT_BLOCK: case VK_FORMAT_BC6H_SFLOAT_BLOCK: return VK_FORMAT_R16G16B16A16_SFLOAT;
    default: return f;
    }
}

// The format the decoder writes through (a view of the substitute: same size class, MUTABLE image).
VkFormat StorageViewFormat(uint8_t kind) {
    switch (kind) {
    case kBc4: return VK_FORMAT_R8_UNORM;
    case kBc5: return VK_FORMAT_R8G8_UNORM;
    case kBc6U: case kBc6S: return VK_FORMAT_R16G16B16A16_UINT;
    case kBc7: return VK_FORMAT_R8G8B8A8_UINT;
    default: return VK_FORMAT_R8G8B8A8_UNORM;
    }
}

uint32_t BlockWords(uint8_t kind) { return (kind == kBc1Rgb || kind == kBc1Rgba || kind == kBc4) ? 2 : 4; }

constexpr VkFormatFeatureFlags kBcFeatureMask =
    VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK_FORMAT_FEATURE_BLIT_SRC_BIT |
    VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT |
    VK_FORMAT_FEATURE_TRANSFER_DST_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_MINMAX_BIT;

bool EnsureDecodePipelines(DeviceData* d) {
    std::lock_guard l(d->decodeMtx);
    if (d->decodeReady || d->decodeFailed) return d->decodeReady;
    VkDevice dev = d->device;
    VkDescriptorSetLayoutBinding b[3] = {
        {0, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
        {1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
        {2, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr}};
    VkDescriptorSetLayoutCreateInfo dci{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, nullptr, 0, 3, b};
    VkPipelineLayoutCreateInfo pci{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    bool ok = d->CreateDescriptorSetLayout(dev, &dci, nullptr, &d->decodeDsl) == VK_SUCCESS;
    pci.setLayoutCount = 1;
    pci.pSetLayouts = &d->decodeDsl;
    ok = ok && d->CreatePipelineLayout(dev, &pci, nullptr, &d->decodePl) == VK_SUCCESS;
    struct Src {
        const uint32_t* code;
        size_t size;
    } srcs[5] = {{kSpvS3tc, sizeof(kSpvS3tc)}, {kSpvRgtcR8, sizeof(kSpvRgtcR8)}, {kSpvRgtcRg8, sizeof(kSpvRgtcRg8)},
                 {kSpvBc6, sizeof(kSpvBc6)}, {kSpvBc7, sizeof(kSpvBc7)}};
    for (int i = 0; ok && i < 5; ++i) {
        VkShaderModuleCreateInfo mci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, nullptr, 0, srcs[i].size, srcs[i].code};
        ok = d->CreateShaderModule(dev, &mci, nullptr, &d->decodeModules[i]) == VK_SUCCESS;
    }
    struct Variant {
        uint8_t kind;
        int module;
        uint32_t c0, c1;
        uint32_t constants;
    } variants[] = {{kBc1Rgb, 0, 0, 1, 2}, {kBc1Rgba, 0, 1, 1, 2}, {kBc2, 0, 1, 2, 2}, {kBc3, 0, 1, 3, 2},
                    {kBc4, 1, 0, 0, 1},    {kBc5, 2, 1, 0, 1},     {kBc6U, 3, 0, 0, 1}, {kBc6S, 3, 1, 0, 1},
                    {kBc7, 4, 0, 0, 0}};
    for (const auto& v : variants) {
        if (!ok) break;
        const uint32_t data[2] = {v.c0, v.c1};
        const VkSpecializationMapEntry entries[2] = {{0, 0, 4}, {1, 4, 4}};
        VkSpecializationInfo spec{v.constants, entries, v.constants * 4u, data};
        VkComputePipelineCreateInfo ci{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
        ci.stage = {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0, VK_SHADER_STAGE_COMPUTE_BIT,
                    d->decodeModules[v.module], "main", v.constants ? &spec : nullptr};
        ci.layout = d->decodePl;
        auto create = [&] {
            return d->CreateComputePipelines(dev, VK_NULL_HANDLE, 1, &ci, nullptr, &d->decodePipes[v.kind]);
        };
        const std::string id = "bc_decoder_" + std::to_string(v.kind);
        CompileGuard& guard = CompileGuard::Get();
        if (guard.Deaths(id) >= 2) ci.flags |= VK_PIPELINE_CREATE_DISABLE_OPTIMIZATION_BIT;
        ok = (guard.On() ? guard.Run(id, guard.Deaths(id) < 2, create) : create()) == VK_SUCCESS;
    }
    if (ok) d->decodeReady = true;
    else d->decodeFailed = true;
    Log("BC emulation: decode pipelines %s", ok ? "ready (Granite BC1-7 decoders)" : "FAILED");
    return ok;
}

// Caller holds d->mtx. 256 bytes of host-visible UBO memory for one decode's parameters.
bool TakeParamsLocked(DeviceData* d, CbState& st, VkBuffer* buf, VkDeviceSize* off, uint8_t** ptr) {
    constexpr VkDeviceSize kChunk = 64 * 1024, kSlot = 256;
    if (st.params.empty() || st.paramUsed + kSlot > kChunk) {
        ParamChunk c;
        if (!d->freeParams.empty()) {
            c = d->freeParams.back();
            d->freeParams.pop_back();
        } else {
            VkBufferCreateInfo bi{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
            bi.size = kChunk;
            bi.usage = VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;
            if (d->CreateBuffer(d->device, &bi, nullptr, &c.buffer) != VK_SUCCESS) return false;
            VkMemoryRequirements req;
            d->GetBufferMemoryRequirements(d->device, c.buffer, &req);
            VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, req.size,
                                    PickMemoryType(d, d->physical, req.memoryTypeBits,
                                                   VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
                                                       VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)};
            if (d->AllocateMemory(d->device, &ai, nullptr, &c.memory) != VK_SUCCESS ||
                d->BindBufferMemory(d->device, c.buffer, c.memory, 0) != VK_SUCCESS ||
                d->MapMemory(d->device, c.memory, 0, VK_WHOLE_SIZE, 0, reinterpret_cast<void**>(&c.map)) != VK_SUCCESS)
                return false;
        }
        st.params.push_back(c);
        st.paramUsed = 0;
    }
    const ParamChunk& c = st.params.back();
    *buf = c.buffer;
    *off = st.paramUsed;
    *ptr = c.map + st.paramUsed;
    st.paramUsed += kSlot;
    return true;
}

// Caller holds d->mtx.
void NoteComputeBindLocked(CbState& st, VkPipelineLayout layout, uint32_t first, uint32_t count,
                           const VkDescriptorSet* sets, uint32_t ndyn, const uint32_t* dyn) {
    auto rec = std::make_shared<BindRec>();
    rec->layout = layout;
    rec->first = first;
    rec->sets.assign(sets, sets + count);
    if (ndyn) rec->dynamic.assign(dyn, dyn + ndyn);
    rec->seq = ++st.seq;
    if (st.computeSets.size() < first + count) st.computeSets.resize(first + count);
    for (uint32_t i = 0; i < count; ++i) st.computeSets[first + i] = rec;
}

// Pass dump: whether `cb` is inside a pass being dumped (its binds and pushes are logged). Caller holds d->mtx.
bool DumpLogLocked(DeviceData* d, VkCommandBuffer cb) {
    if (!DumpDir()) return false;
    auto it = d->cbs.find(cb);
    return it != d->cbs.end() && it->second.dumping && !it->second.passViews.empty();
}
void DumpLogWrites(DeviceData* d, VkCommandBuffer cb, uint32_t setIndex, uint32_t count, const VkWriteDescriptorSet* w) {
    std::lock_guard l(d->mtx);
    if (!DumpLogLocked(d, cb)) return;
    for (uint32_t i = 0; i < count; ++i) {
        const VkWriteDescriptorSet& x = w[i];
        if (x.pImageInfo && (x.descriptorType == VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE ||
                             x.descriptorType == VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER ||
                             x.descriptorType == VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)) {
            for (uint32_t k = 0; k < x.descriptorCount; ++k) {
                const VkDescriptorImageInfo& ii = x.pImageInfo[k];
                auto vi = d->viewRecs.find(ii.imageView);
                const ImgRec* ir = nullptr;
                if (vi != d->viewRecs.end()) {
                    auto it = d->imgRecs.find(vi->second.image);
                    if (it != d->imgRecs.end()) ir = &it->second;
                }
                auto& sampled = d->cbs[cb].passSampled;
                if (ii.imageView && sampled.size() < 8 &&
                    std::find(sampled.begin(), sampled.end(), std::make_pair(ii.imageView, ii.imageLayout)) == sampled.end())
                    sampled.emplace_back(ii.imageView, ii.imageLayout);
                Log("dump:   push set %u binding %u[%u] type %d view %p fmt %d image fmt %d %ux%u layout %d sampler %p",
                    setIndex, x.dstBinding, x.dstArrayElement + k, x.descriptorType, (void*)ii.imageView,
                    vi != d->viewRecs.end() ? (int)vi->second.format : -1, ir ? (int)ir->format : -1,
                    ir ? ir->extent.width : 0, ir ? ir->extent.height : 0, ii.imageLayout, (void*)ii.sampler);
            }
        } else if (x.pBufferInfo && (x.descriptorType == VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER ||
                                     x.descriptorType == VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)) {
            for (uint32_t k = 0; k < x.descriptorCount; ++k)
                Log("dump:   push set %u binding %u[%u] type %d buffer %p +%llu size %lld", setIndex, x.dstBinding,
                    x.dstArrayElement + k, x.descriptorType, (void*)x.pBufferInfo[k].buffer,
                    (unsigned long long)x.pBufferInfo[k].offset, (long long)x.pBufferInfo[k].range);
        } else {
            Log("dump:   push set %u binding %u type %d count %u", setIndex, x.dstBinding, x.descriptorType,
                x.descriptorCount);
        }
    }
}

VKAPI_ATTR void VKAPI_CALL CmdBindPipeline(VkCommandBuffer cb, VkPipelineBindPoint bp, VkPipeline pipeline) {
    DeviceData* d = FindDevice(cb);
    if (DumpDir()) {
        std::lock_guard l(d->mtx);
        if (DumpLogLocked(d, cb)) Log("dump:   bind pipeline %p (bind point %d)", (void*)pipeline, bp);
    }
    if (bp == VK_PIPELINE_BIND_POINT_GRAPHICS && Marks()) {
        std::lock_guard l(d->mtx);
        d->cbs[cb].graphicsPipeline = pipeline;
    }
    if (bp == VK_PIPELINE_BIND_POINT_COMPUTE) {
        std::lock_guard l(d->mtx);
        d->cbs[cb].computePipeline = pipeline;
    }
    d->CmdBindPipeline(cb, bp, pipeline);
}

VKAPI_ATTR void VKAPI_CALL CmdBindDescriptorSets(VkCommandBuffer cb, VkPipelineBindPoint bp, VkPipelineLayout layout,
                                                 uint32_t first, uint32_t count, const VkDescriptorSet* sets,
                                                 uint32_t ndyn, const uint32_t* dyn) {
    DeviceData* d = FindDevice(cb);
    if (bp == VK_PIPELINE_BIND_POINT_COMPUTE) {
        std::lock_guard l(d->mtx);
        NoteComputeBindLocked(d->cbs[cb], layout, first, count, sets, ndyn, dyn);
    }
    d->CmdBindDescriptorSets(cb, bp, layout, first, count, sets, ndyn, dyn);
}

// Every buffer that can be a copy source may also be read by the BC decoder as an SSBO.
VKAPI_ATTR VkResult VKAPI_CALL CreateBuffer(VkDevice device, const VkBufferCreateInfo* ci,
                                            const VkAllocationCallbacks* alloc, VkBuffer* out) {
    DeviceData* d = FindDevice(device);
    if (!(ci->usage & VK_BUFFER_USAGE_TRANSFER_SRC_BIT) || (ci->usage & VK_BUFFER_USAGE_STORAGE_BUFFER_BIT))
        return d->CreateBuffer(device, ci, alloc, out);
    VkBufferCreateInfo copy = *ci;
    copy.usage |= VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
    return d->CreateBuffer(device, &copy, alloc, out);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateImage(VkDevice device, const VkImageCreateInfo* ci,
                                           const VkAllocationCallbacks* alloc, VkImage* out) {
    DeviceData* d = FindDevice(device);
    if (!IsBcFormat(ci->format)) {
        const VkResult r = d->CreateImage(device, ci, alloc, out);
        if (r == VK_SUCCESS && (DumpDir() || Trace())) {
            std::lock_guard l(d->mtx);
            d->imgRecs[*out] = {ci->format, ci->extent, ci->usage};
        }
        return r;
    }
    VkImageCreateInfo copy = *ci;
    copy.format = Substitute(ci->format);
    copy.flags &= ~VK_IMAGE_CREATE_BLOCK_TEXEL_VIEW_COMPATIBLE_BIT;
    copy.flags |= VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT | VK_IMAGE_CREATE_EXTENDED_USAGE_BIT;
    copy.usage |= VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    Unlinker un;
    static const uint32_t kStrip[] = {VK_STRUCTURE_TYPE_IMAGE_FORMAT_LIST_CREATE_INFO};
    un.Strip(&copy, kStrip);
    const VkResult r = d->CreateImage(device, &copy, alloc, out);
    if (r != VK_SUCCESS) {
        Log("BC emulation: vkCreateImage %u -> %u failed (%d)", ci->format, copy.format, r);
        return r;
    }
    BcImage bi{KindOf(ci->format), ci->format, copy.format, ci->imageType, ci->mipLevels, ci->arrayLayers, {}};
    bi.storageViews.assign(ci->mipLevels, VK_NULL_HANDLE);
    {
        std::lock_guard l(d->mtx);
        d->bcImages[*out] = std::move(bi);
    }
    const uint64_t n = d->bcCreated.fetch_add(1, std::memory_order_relaxed) + 1;
    if (n == 1)
        Log("BC emulation: first BC image (format %u -> %u, %ux%u, %u mips)", ci->format, copy.format,
            ci->extent.width, ci->extent.height, ci->mipLevels);
    if (ci->format == VK_FORMAT_BC4_SNORM_BLOCK || ci->format == VK_FORMAT_BC5_SNORM_BLOCK) {
        if (!d->warnedBcSnorm.exchange(true))
            Log("BC emulation: WARNING BC4/BC5 SNORM decoded as UNORM (format %u)", ci->format);
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyImage(VkDevice device, VkImage image, const VkAllocationCallbacks* alloc) {
    DeviceData* d = FindDevice(device);
    std::vector<VkImageView> views;
    {
        std::lock_guard l(d->mtx);
        auto it = d->bcImages.find(image);
        if (it != d->bcImages.end()) {
            views = std::move(it->second.storageViews);
            d->bcImages.erase(it);
        }
        d->imgRecs.erase(image);
    }
    for (VkImageView v : views)
        if (v) d->DestroyImageView(device, v, nullptr);
    d->DestroyImage(device, image, alloc);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateImageView(VkDevice device, const VkImageViewCreateInfo* ci,
                                               const VkAllocationCallbacks* alloc, VkImageView* out) {
    DeviceData* d = FindDevice(device);
    VkFormat subst = VK_FORMAT_UNDEFINED;
    {
        std::lock_guard l(d->mtx);
        auto it = d->bcImages.find(ci->image);
        if (it == d->bcImages.end()) {
            const VkResult r = d->CreateImageView(device, ci, alloc, out);
            if (r == VK_SUCCESS && DumpDir())
                d->viewRecs[*out] = {ci->image, ci->format, ci->subresourceRange.baseMipLevel,
                                     ci->subresourceRange.baseArrayLayer};
            return r; // (d->mtx held: the driver call takes no layer lock)
        }
        subst = it->second.subst;
    }
    VkImageViewCreateInfo copy = *ci;
    if (IsBcFormat(ci->format)) {
        copy.format = Substitute(ci->format);
    } else {
        d->bcOtherViews.fetch_add(1, std::memory_order_relaxed);
        if (!d->warnedBcView.exchange(true))
            Log("BC emulation: WARNING view format %u on a BC image: made as %u (holds decoded texels, not blocks)",
                ci->format, subst);
        copy.format = subst;
    }
    // An sRGB view of a STORAGE image: restrict the view's usage (sRGB has no storage).
    VkImageViewUsageCreateInfo usage{VK_STRUCTURE_TYPE_IMAGE_VIEW_USAGE_CREATE_INFO, copy.pNext,
                                     VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
                                         VK_IMAGE_USAGE_TRANSFER_DST_BIT};
    if (copy.format == VK_FORMAT_R8G8B8A8_SRGB &&
        !FindInChain<VkImageViewUsageCreateInfo>(ci->pNext, VK_STRUCTURE_TYPE_IMAGE_VIEW_USAGE_CREATE_INFO))
        copy.pNext = &usage;
    return d->CreateImageView(device, &copy, alloc, out);
}

struct BcRegion {
    VkDeviceSize bufferOffset;
    uint32_t rowLength, imageHeight;
    VkImageSubresourceLayers sub;
    VkOffset3D offset;
    VkExtent3D extent;
};

// Records the decode of `regions` from `src` into the BC image `dst` (in `layout`). True when handled.
bool DecodeUpload(DeviceData* d, VkCommandBuffer cb, VkBuffer src, VkImage dst, VkImageLayout layout,
                  const std::vector<BcRegion>& regions) {
    static const bool decodeOff = [] { // BONFIRE_MALI_BC_DECODE=0: uploads dropped (a test)
        const char* e = std::getenv("BONFIRE_MALI_BC_DECODE");
        return e && *e == '0';
    }();
    if (decodeOff) return true;
    if (!EnsureDecodePipelines(d)) return false;
    uint8_t kind;
    std::vector<VkImageView> views(regions.size());
    std::vector<VkDescriptorSet> sets(regions.size());
    VkPipeline savedPipe;
    std::vector<std::shared_ptr<BindRec>> savedSets;
    struct P {
        VkBuffer buf;
        VkDeviceSize off;
    };
    std::vector<P> params(regions.size());
    {
        std::lock_guard l(d->mtx);
        auto it = d->bcImages.find(dst);
        if (it == d->bcImages.end()) return false;
        BcImage& bi = it->second;
        kind = bi.kind;
        if (bi.type != VK_IMAGE_TYPE_2D) {
            if (!d->warnedBc3d.exchange(true))
                Log("BC emulation: WARNING non-2D BC image upload skipped (type %d)", bi.type);
            return false;
        }
        for (size_t i = 0; i < regions.size(); ++i) {
            const uint32_t mip = regions[i].sub.mipLevel;
            if (mip >= bi.storageViews.size()) return false;
            if (!bi.storageViews[mip]) {
                VkImageViewUsageCreateInfo vu{VK_STRUCTURE_TYPE_IMAGE_VIEW_USAGE_CREATE_INFO, nullptr,
                                              VK_IMAGE_USAGE_STORAGE_BIT};
                VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
                vi.pNext = &vu;
                vi.image = dst;
                vi.viewType = VK_IMAGE_VIEW_TYPE_2D_ARRAY;
                vi.format = StorageViewFormat(kind);
                vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, mip, 1, 0, bi.layers};
                if (d->CreateImageView(d->device, &vi, nullptr, &bi.storageViews[mip]) != VK_SUCCESS) return false;
            }
            views[i] = bi.storageViews[mip];
        }
        CbState& st = d->cbs[cb];
        savedPipe = st.computePipeline;
        savedSets = st.computeSets;
        for (size_t i = 0; i < regions.size(); ++i) {
            const BcRegion& r = regions[i];
            uint8_t* ptr;
            if (!TakeParamsLocked(d, st, &params[i].buf, &params[i].off, &ptr)) return false;
            const uint32_t rowTexels = r.rowLength ? r.rowLength : r.extent.width;
            const uint32_t heightTexels = r.imageHeight ? r.imageHeight : r.extent.height;
            const uint32_t rowBlocks = (rowTexels + 3) / 4;
            const int32_t p[4] = {int32_t(r.extent.width), int32_t(r.extent.height), r.offset.x, r.offset.y};
            const uint32_t u[5] = {uint32_t((r.bufferOffset & 63) / 4), rowBlocks,
                                   rowBlocks * ((heightTexels + 3) / 4), BlockWords(kind), r.sub.baseArrayLayer};
            std::memcpy(ptr, p, sizeof(p));
            std::memcpy(ptr + sizeof(p), u, sizeof(u));
        }
    }
    for (size_t i = 0; i < regions.size(); ++i) {
        sets[i] = AllocatePushSet(d, cb, d->decodeDsl);
        if (!sets[i]) return false;
    }
    // Writes: image, the source buffer from a 64-byte aligned offset, the parameters.
    for (size_t i = 0; i < regions.size(); ++i) {
        VkDescriptorImageInfo img{VK_NULL_HANDLE, views[i], VK_IMAGE_LAYOUT_GENERAL};
        // Exactly the blocks the region reads: VK_WHOLE_SIZE of a large staging buffer can exceed
        // maxStorageBufferRange (the decode then faults: device lost at the first 3D scene).
        const BcRegion& rg = regions[i];
        const VkDeviceSize rowTexels = rg.rowLength ? rg.rowLength : rg.extent.width;
        const VkDeviceSize heightTexels = rg.imageHeight ? rg.imageHeight : rg.extent.height;
        const VkDeviceSize layerBytes = ((rowTexels + 3) / 4) * ((heightTexels + 3) / 4) * BlockWords(kind) * 4;
        const VkDeviceSize range = (rg.bufferOffset & 63) + layerBytes * std::max(1u, rg.sub.layerCount);
        if (range > d->maxSsboRange) {
            if (!d->warnedBcRange.exchange(true))
                Log("BC emulation: WARNING an upload of %llu bytes exceeds maxStorageBufferRange: skipped",
                    (unsigned long long)range);
            return false;
        }
        VkDescriptorBufferInfo in{src, rg.bufferOffset & ~VkDeviceSize(63), (range + 3) & ~VkDeviceSize(3)};
        VkDescriptorBufferInfo par{params[i].buf, params[i].off, 256};
        VkWriteDescriptorSet w[3] = {
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, sets[i], 0, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, &img},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, sets[i], 1, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
             nullptr, &in},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, sets[i], 2, 0, 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
             nullptr, &par}};
        d->UpdateDescriptorSets(d->device, 3, w, 0, nullptr);
    }
    // To GENERAL (from the layout the copy names), after whatever wrote the source buffer, and back.
    std::vector<VkImageMemoryBarrier> to, back;
    std::vector<std::pair<uint32_t, uint32_t>> seen; // (mip, base layer) already in the list
    for (const BcRegion& r : regions) {
        auto key = std::make_pair(r.sub.mipLevel, r.sub.baseArrayLayer);
        if (std::find(seen.begin(), seen.end(), key) != seen.end()) continue;
        seen.push_back(key);
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.srcAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
        b.dstAccessMask = VK_ACCESS_SHADER_WRITE_BIT;
        b.oldLayout = layout;
        b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
        b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b.image = dst;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, r.sub.mipLevel, 1, r.sub.baseArrayLayer, r.sub.layerCount};
        to.push_back(b);
        b.srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT;
        b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
        b.oldLayout = VK_IMAGE_LAYOUT_GENERAL;
        b.newLayout = layout;
        back.push_back(b);
    }
    VkMemoryBarrier mb{VK_STRUCTURE_TYPE_MEMORY_BARRIER, nullptr, VK_ACCESS_MEMORY_WRITE_BIT,
                       VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_UNIFORM_READ_BIT};
    d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 1, &mb, 0,
                          nullptr, static_cast<uint32_t>(to.size()), to.data());
    d->CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, d->decodePipes[kind]);
    for (size_t i = 0; i < regions.size(); ++i) {
        const BcRegion& r = regions[i];
        d->CmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, d->decodePl, 0, 1, &sets[i], 0, nullptr);
        d->CmdDispatch(cb, (r.extent.width + 7) / 8, (r.extent.height + 7) / 8, r.sub.layerCount);
    }
    d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr,
                          0, nullptr, static_cast<uint32_t>(back.size()), back.data());
    // The application's compute state, as it was.
    if (savedPipe) d->CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, savedPipe);
    std::vector<BindRec*> recs;
    for (auto& r : savedSets)
        if (r && std::find(recs.begin(), recs.end(), r.get()) == recs.end()) recs.push_back(r.get());
    std::sort(recs.begin(), recs.end(), [](BindRec* a, BindRec* b) { return a->seq < b->seq; });
    for (BindRec* r : recs)
        d->CmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, r->layout, r->first,
                                 static_cast<uint32_t>(r->sets.size()), r->sets.data(),
                                 static_cast<uint32_t>(r->dynamic.size()), r->dynamic.data());
    {
        std::lock_guard l(d->mtx);
        CbState& st = d->cbs[cb];
        st.computePipeline = savedPipe;
        st.computeSets = std::move(savedSets);
    }
    const uint64_t n = d->bcUploads.fetch_add(1, std::memory_order_relaxed) + 1;
    d->bcRegions.fetch_add(regions.size(), std::memory_order_relaxed);
    if ((n & (n - 1)) == 0)
        Log("BC emulation: %llu uploads decoded (%llu regions, %llu BC images made)", (unsigned long long)n,
            (unsigned long long)d->bcRegions.load(), (unsigned long long)d->bcCreated.load());
    return true;
}

bool IsBcImage(DeviceData* d, VkImage image) {
    std::lock_guard l(d->mtx);
    return d->bcImages.count(image) != 0;
}

VKAPI_ATTR void VKAPI_CALL CmdCopyBufferToImage(VkCommandBuffer cb, VkBuffer src, VkImage dst, VkImageLayout layout,
                                                uint32_t n, const VkBufferImageCopy* regions) {
    DeviceData* d = FindDevice(cb);
    if (Trace() && !IsBcImage(d, dst) && n && d->copiesTraced.fetch_add(1, std::memory_order_relaxed) < 300) {
        uint32_t fmt = 0, w = 0, h = 0;
        {
            std::lock_guard l(d->mtx);
            auto it = d->imgRecs.find(dst);
            if (it != d->imgRecs.end()) fmt = it->second.format, w = it->second.extent.width, h = it->second.extent.height;
        }
        Log("trace: copy buffer %p -> image %p (fmt %u %ux%u) layout %d, %u regions, first +%llu row %u at %d,%d %ux%u mip %u",
            (void*)src, (void*)dst, fmt, w, h, layout, n, (unsigned long long)regions[0].bufferOffset,
            regions[0].bufferRowLength, regions[0].imageOffset.x, regions[0].imageOffset.y, regions[0].imageExtent.width,
            regions[0].imageExtent.height, regions[0].imageSubresource.mipLevel);
    }
    Mark(d, cb, "before copy buffer %p -> image %p, %u regions, first %ux%u mip %u%s", (void*)src, (void*)dst, n,
         n ? regions[0].imageExtent.width : 0u, n ? regions[0].imageExtent.height : 0u,
         n ? regions[0].imageSubresource.mipLevel : 0u, IsBcImage(d, dst) ? " (BC decode)" : "");
    struct After {
        DeviceData* d;
        VkCommandBuffer cb;
        ~After() { Mark(d, cb, "after copy buffer to image"); }
    } after{d, cb};
    if (!IsBcImage(d, dst)) return d->CmdCopyBufferToImage(cb, src, dst, layout, n, regions);
    std::vector<BcRegion> r(n);
    for (uint32_t i = 0; i < n; ++i)
        r[i] = {regions[i].bufferOffset, regions[i].bufferRowLength, regions[i].bufferImageHeight,
                regions[i].imageSubresource, regions[i].imageOffset, regions[i].imageExtent};
    if (!DecodeUpload(d, cb, src, dst, layout, r)) d->bcSkipped.fetch_add(1, std::memory_order_relaxed);
}

void CopyBufferToImage2(DeviceData* d, PFN_vkCmdCopyBufferToImage2 next, VkCommandBuffer cb,
                        const VkCopyBufferToImageInfo2* info) {
    if (!IsBcImage(d, info->dstImage)) return next(cb, info);
    std::vector<BcRegion> r(info->regionCount);
    for (uint32_t i = 0; i < info->regionCount; ++i) {
        const auto& g = info->pRegions[i];
        r[i] = {g.bufferOffset, g.bufferRowLength, g.bufferImageHeight, g.imageSubresource, g.imageOffset, g.imageExtent};
    }
    if (!DecodeUpload(d, cb, info->srcBuffer, info->dstImage, info->dstImageLayout, r))
        d->bcSkipped.fetch_add(1, std::memory_order_relaxed);
}
VKAPI_ATTR void VKAPI_CALL CmdCopyBufferToImage2(VkCommandBuffer cb, const VkCopyBufferToImageInfo2* info) {
    DeviceData* d = FindDevice(cb);
    CopyBufferToImage2(d, d->CmdCopyBufferToImage2 ? d->CmdCopyBufferToImage2 : d->CmdCopyBufferToImage2KHR, cb, info);
}
VKAPI_ATTR void VKAPI_CALL CmdCopyBufferToImage2KHR(VkCommandBuffer cb, const VkCopyBufferToImageInfo2* info) {
    DeviceData* d = FindDevice(cb);
    CopyBufferToImage2(d, d->CmdCopyBufferToImage2KHR ? d->CmdCopyBufferToImage2KHR : d->CmdCopyBufferToImage2, cb,
                       info);
}

VKAPI_ATTR void VKAPI_CALL CmdCopyImage(VkCommandBuffer cb, VkImage src, VkImageLayout srcLayout, VkImage dst,
                                        VkImageLayout dstLayout, uint32_t n, const VkImageCopy* regions) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before copy image %p (layout %d) -> %p (layout %d), %u regions, first %ux%u aspect 0x%x", (void*)src,
         srcLayout, (void*)dst, dstLayout, n, n ? regions[0].extent.width : 0u, n ? regions[0].extent.height : 0u,
         n ? regions[0].srcSubresource.aspectMask : 0u);
    struct After {
        DeviceData* d;
        VkCommandBuffer cb;
        ~After() { Mark(d, cb, "after copy image"); }
    } after{d, cb};
    VkFormat s = VK_FORMAT_UNDEFINED, t = VK_FORMAT_UNDEFINED;
    {
        std::lock_guard l(d->mtx);
        auto a = d->bcImages.find(src), b = d->bcImages.find(dst);
        if (a != d->bcImages.end()) s = a->second.subst;
        if (b != d->bcImages.end()) t = b->second.subst;
    }
    if (s == VK_FORMAT_UNDEFINED && t == VK_FORMAT_UNDEFINED)
        return d->CmdCopyImage(cb, src, srcLayout, dst, dstLayout, n, regions);
    auto cls = [](VkFormat f) { return f == VK_FORMAT_R8G8B8A8_SRGB ? VK_FORMAT_R8G8B8A8_UNORM : f; };
    if (s != VK_FORMAT_UNDEFINED && t != VK_FORMAT_UNDEFINED && cls(s) == cls(t))
        return d->CmdCopyImage(cb, src, srcLayout, dst, dstLayout, n, regions); // BC to BC: texel coordinates
    d->bcSkipped.fetch_add(1, std::memory_order_relaxed);
    if (!d->warnedBcCopy.exchange(true))
        Log("BC emulation: WARNING image copy between a BC image and another format skipped (%u -> %u)", s, t);
}

VKAPI_ATTR void VKAPI_CALL CmdCopyImageToBuffer(VkCommandBuffer cb, VkImage src, VkImageLayout layout, VkBuffer dst,
                                                uint32_t n, const VkBufferImageCopy* regions) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before copy image %p (layout %d) -> buffer %p, %u regions, aspect 0x%x", (void*)src, layout, (void*)dst,
         n, n ? regions[0].imageSubresource.aspectMask : 0u);
    struct After {
        DeviceData* d;
        VkCommandBuffer cb;
        ~After() { Mark(d, cb, "after copy image to buffer"); }
    } after{d, cb};
    if (!IsBcImage(d, src)) return d->CmdCopyImageToBuffer(cb, src, layout, dst, n, regions);
    d->bcSkipped.fetch_add(1, std::memory_order_relaxed);
    if (!d->warnedBcDownload.exchange(true)) Log("BC emulation: WARNING download of a BC image skipped (it holds decoded texels)");
}

// ---------------------------------------------------------------------------------------------------------------
// Device-level entry points (only reached for an active device).

VKAPI_ATTR void VKAPI_CALL CmdPushDescriptorSetKHR(VkCommandBuffer cb, VkPipelineBindPoint bp, VkPipelineLayout layout,
                                                   uint32_t setIndex, uint32_t count, const VkWriteDescriptorSet* writes) {
    DeviceData* d = FindDevice(cb);
    if (!d) return;
    VkDescriptorSetLayout dsl = VK_NULL_HANDLE;
    const LayoutInfo* li = nullptr;
    {
        std::lock_guard l(d->mtx);
        auto it = d->pipelineLayouts.find(layout);
        if (it != d->pipelineLayouts.end() && setIndex < it->second.size()) dsl = it->second[setIndex];
        auto li_it = d->layouts.find(dsl);
        if (li_it != d->layouts.end()) li = &li_it->second; // stable: entries erased only when the app destroys it
    }
    if (!dsl) return;
    if (DumpDir()) DumpLogWrites(d, cb, setIndex, count, writes);
    VkDescriptorSet set = AllocatePushSet(d, cb, dsl);
    if (!set) return;
    Scratch s;
    std::vector<VkWriteDescriptorSet> w(writes, writes + count);
    for (auto& x : w) {
        x.dstSet = set;
        PatchWrite(d, x, li, s);
    }
    FillUnwritten(d, set, li, w, s);
    d->UpdateDescriptorSets(d->device, static_cast<uint32_t>(w.size()), w.data(), 0, nullptr);
    d->CmdBindDescriptorSets(cb, bp, layout, setIndex, 1, &set, 0, nullptr);
    if (bp == VK_PIPELINE_BIND_POINT_COMPUTE) {
        std::lock_guard l(d->mtx);
        NoteComputeBindLocked(d->cbs[cb], layout, setIndex, 1, &set, 0, nullptr);
    }
    if (d->pushes.fetch_add(1, std::memory_order_relaxed) == 0)
        Log("push emulation: first vkCmdPushDescriptorSetKHR (set %u, %u writes) -> allocated set bound", setIndex, count);
}

VKAPI_ATTR void VKAPI_CALL CmdPushDescriptorSetWithTemplateKHR(VkCommandBuffer cb, VkDescriptorUpdateTemplate templ,
                                                               VkPipelineLayout layout, uint32_t setIndex,
                                                               const void* data) {
    DeviceData* d = FindDevice(cb);
    if (!d) return;
    TemplateInfo ti{};
    {
        std::lock_guard l(d->mtx);
        auto it = d->pushTemplates.find(templ);
        if (it == d->pushTemplates.end()) return;
        ti = it->second;
    }
    VkDescriptorSet set = AllocatePushSet(d, cb, ti.dsl);
    if (!set) return;
    d->UpdateDescriptorSetWithTemplate(d->device, set, templ, data);
    d->CmdBindDescriptorSets(cb, ti.bindPoint, layout, setIndex, 1, &set, 0, nullptr);
    if (ti.bindPoint == VK_PIPELINE_BIND_POINT_COMPUTE) {
        std::lock_guard l(d->mtx);
        NoteComputeBindLocked(d->cbs[cb], layout, setIndex, 1, &set, 0, nullptr);
    }
    if (d->templatePushes.fetch_add(1, std::memory_order_relaxed) == 0)
        Log("push emulation: first vkCmdPushDescriptorSetWithTemplateKHR (null handles in template data are NOT patched)");
}

VKAPI_ATTR VkResult VKAPI_CALL CreateDescriptorSetLayout(VkDevice device, const VkDescriptorSetLayoutCreateInfo* ci,
                                                         const VkAllocationCallbacks* alloc, VkDescriptorSetLayout* out) {
    DeviceData* d = FindDevice(device);
    VkDescriptorSetLayoutCreateInfo copy = *ci;
    const bool push = (copy.flags & kPushDescFlag) != 0;
    copy.flags &= ~kPushDescFlag;
    const VkResult r = d->CreateDescriptorSetLayout(device, &copy, alloc, out);
    if (r == VK_SUCCESS) {
        LayoutInfo li;
        li.push = push;
        for (uint32_t i = 0; i < ci->bindingCount; ++i) {
            const auto& b = ci->pBindings[i];
            li.bindings.push_back({b.binding, b.descriptorCount, b.descriptorType, b.pImmutableSamplers != nullptr});
        }
        std::lock_guard l(d->mtx);
        d->layouts[*out] = std::move(li);
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyDescriptorSetLayout(VkDevice device, VkDescriptorSetLayout dsl,
                                                      const VkAllocationCallbacks* alloc) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        d->layouts.erase(dsl);
    }
    d->DestroyDescriptorSetLayout(device, dsl, alloc);
}

VKAPI_ATTR VkResult VKAPI_CALL CreatePipelineLayout(VkDevice device, const VkPipelineLayoutCreateInfo* ci,
                                                    const VkAllocationCallbacks* alloc, VkPipelineLayout* out) {
    DeviceData* d = FindDevice(device);
    const VkResult r = d->CreatePipelineLayout(device, ci, alloc, out);
    if (r == VK_SUCCESS) {
        std::lock_guard l(d->mtx);
        d->pipelineLayouts[*out].assign(ci->pSetLayouts, ci->pSetLayouts + ci->setLayoutCount);
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyPipelineLayout(VkDevice device, VkPipelineLayout pl, const VkAllocationCallbacks* alloc) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        d->pipelineLayouts.erase(pl);
    }
    d->DestroyPipelineLayout(device, pl, alloc);
}

VKAPI_ATTR VkResult VKAPI_CALL AllocateDescriptorSets(VkDevice device, const VkDescriptorSetAllocateInfo* ai,
                                                      VkDescriptorSet* sets) {
    DeviceData* d = FindDevice(device);
    const VkResult r = d->AllocateDescriptorSets(device, ai, sets);
    if (r == VK_SUCCESS) {
        std::lock_guard l(d->mtx);
        auto& list = d->poolSets[ai->descriptorPool];
        for (uint32_t i = 0; i < ai->descriptorSetCount; ++i) {
            d->sets[sets[i]] = ai->pSetLayouts[i];
            list.push_back(sets[i]);
        }
    }
    return r;
}

void ForgetPoolSetsLocked(DeviceData* d, VkDescriptorPool pool) {
    auto it = d->poolSets.find(pool);
    if (it == d->poolSets.end()) return;
    for (VkDescriptorSet s : it->second) d->sets.erase(s);
    d->poolSets.erase(it);
}

VKAPI_ATTR VkResult VKAPI_CALL FreeDescriptorSets(VkDevice device, VkDescriptorPool pool, uint32_t n,
                                                  const VkDescriptorSet* sets) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        for (uint32_t i = 0; i < n; ++i) d->sets.erase(sets[i]);
        auto it = d->poolSets.find(pool);
        if (it != d->poolSets.end()) {
            auto& v = it->second;
            std::unordered_set<VkDescriptorSet> gone(sets, sets + n);
            v.erase(std::remove_if(v.begin(), v.end(), [&](VkDescriptorSet s) { return gone.count(s) != 0; }), v.end());
        }
    }
    return d->FreeDescriptorSets(device, pool, n, sets);
}

VKAPI_ATTR VkResult VKAPI_CALL ResetDescriptorPool(VkDevice device, VkDescriptorPool pool, VkDescriptorPoolResetFlags f) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        ForgetPoolSetsLocked(d, pool);
    }
    return d->ResetDescriptorPool(device, pool, f);
}

VKAPI_ATTR void VKAPI_CALL DestroyDescriptorPool(VkDevice device, VkDescriptorPool pool, const VkAllocationCallbacks* a) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        ForgetPoolSetsLocked(d, pool);
    }
    d->DestroyDescriptorPool(device, pool, a);
}

VKAPI_ATTR void VKAPI_CALL UpdateDescriptorSets(VkDevice device, uint32_t nw, const VkWriteDescriptorSet* writes,
                                                uint32_t nc, const VkCopyDescriptorSet* copies) {
    DeviceData* d = FindDevice(device);
    bool any = false;
    for (uint32_t i = 0; i < nw && !any; ++i) any = WriteHasNull(writes[i]);
    if (!any) return d->UpdateDescriptorSets(device, nw, writes, nc, copies);
    Scratch s;
    std::vector<VkWriteDescriptorSet> w(writes, writes + nw);
    {
        std::lock_guard l(d->mtx);
        for (auto& x : w) {
            const LayoutInfo* li = nullptr;
            auto si = d->sets.find(x.dstSet);
            if (si != d->sets.end()) {
                auto li_it = d->layouts.find(si->second);
                if (li_it != d->layouts.end()) li = &li_it->second;
            }
            PatchWrite(d, x, li, s);
        }
    }
    d->UpdateDescriptorSets(device, nw, w.data(), nc, copies);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateDescriptorUpdateTemplate(VkDevice device, const VkDescriptorUpdateTemplateCreateInfo* ci,
                                                              const VkAllocationCallbacks* alloc,
                                                              VkDescriptorUpdateTemplate* out) {
    DeviceData* d = FindDevice(device);
    auto next = d->CreateDescriptorUpdateTemplate ? d->CreateDescriptorUpdateTemplate : d->CreateDescriptorUpdateTemplateKHR;
    if (static_cast<uint32_t>(ci->templateType) != kTemplatePush) return next(device, ci, alloc, out);
    VkDescriptorSetLayout dsl = VK_NULL_HANDLE;
    {
        std::lock_guard l(d->mtx);
        auto it = d->pipelineLayouts.find(ci->pipelineLayout);
        if (it != d->pipelineLayouts.end() && ci->set < it->second.size()) dsl = it->second[ci->set];
    }
    VkDescriptorUpdateTemplateCreateInfo copy = *ci;
    copy.templateType = VK_DESCRIPTOR_UPDATE_TEMPLATE_TYPE_DESCRIPTOR_SET;
    copy.descriptorSetLayout = dsl;
    const VkResult r = next(device, &copy, alloc, out);
    if (r == VK_SUCCESS) {
        std::lock_guard l(d->mtx);
        d->pushTemplates[*out] = {ci->pipelineBindPoint, ci->pipelineLayout, ci->set, dsl};
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyDescriptorUpdateTemplate(VkDevice device, VkDescriptorUpdateTemplate t,
                                                           const VkAllocationCallbacks* a) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        d->pushTemplates.erase(t);
    }
    d->DestroyDescriptorUpdateTemplate(device, t, a);
}

void PatchVertexBuffers(DeviceData* d, uint32_t n, const VkBuffer* in, const VkDeviceSize* offs, const VkDeviceSize* sizes,
                        std::vector<VkBuffer>& b, std::vector<VkDeviceSize>& o, std::vector<VkDeviceSize>& s) {
    b.assign(in, in + n);
    o.assign(offs, offs + n);
    if (sizes) s.assign(sizes, sizes + n);
    for (uint32_t i = 0; i < n; ++i) {
        if (b[i] != VK_NULL_HANDLE) continue;
        b[i] = d->dummyBuffer;
        o[i] = 0;
        if (sizes) s[i] = VK_WHOLE_SIZE;
        d->nullVertex.fetch_add(1, std::memory_order_relaxed);
    }
}

VKAPI_ATTR void VKAPI_CALL CmdBindVertexBuffers(VkCommandBuffer cb, uint32_t first, uint32_t n, const VkBuffer* buffers,
                                                const VkDeviceSize* offsets) {
    DeviceData* d = FindDevice(cb);
    if (std::find(buffers, buffers + n, VK_NULL_HANDLE) == buffers + n)
        return d->CmdBindVertexBuffers(cb, first, n, buffers, offsets);
    std::vector<VkBuffer> b;
    std::vector<VkDeviceSize> o, s;
    PatchVertexBuffers(d, n, buffers, offsets, nullptr, b, o, s);
    d->CmdBindVertexBuffers(cb, first, n, b.data(), o.data());
}

void BindVertexBuffers2(DeviceData* d, PFN_vkCmdBindVertexBuffers2 next, VkCommandBuffer cb, uint32_t first, uint32_t n,
                        const VkBuffer* buffers, const VkDeviceSize* offsets, const VkDeviceSize* sizes,
                        const VkDeviceSize* strides) {
    if (!buffers || std::find(buffers, buffers + n, VK_NULL_HANDLE) == buffers + n)
        return next(cb, first, n, buffers, offsets, sizes, strides);
    std::vector<VkBuffer> b;
    std::vector<VkDeviceSize> o, s;
    PatchVertexBuffers(d, n, buffers, offsets, sizes, b, o, s);
    next(cb, first, n, b.data(), o.data(), sizes ? s.data() : nullptr, strides);
}

VKAPI_ATTR void VKAPI_CALL CmdBindVertexBuffers2(VkCommandBuffer cb, uint32_t first, uint32_t n, const VkBuffer* buffers,
                                                 const VkDeviceSize* offsets, const VkDeviceSize* sizes,
                                                 const VkDeviceSize* strides) {
    DeviceData* d = FindDevice(cb);
    BindVertexBuffers2(d, d->CmdBindVertexBuffers2 ? d->CmdBindVertexBuffers2 : d->CmdBindVertexBuffers2EXT, cb, first, n,
                       buffers, offsets, sizes, strides);
}

VKAPI_ATTR void VKAPI_CALL CmdBindVertexBuffers2EXT(VkCommandBuffer cb, uint32_t first, uint32_t n, const VkBuffer* buffers,
                                                    const VkDeviceSize* offsets, const VkDeviceSize* sizes,
                                                    const VkDeviceSize* strides) {
    DeviceData* d = FindDevice(cb);
    BindVertexBuffers2(d, d->CmdBindVertexBuffers2EXT ? d->CmdBindVertexBuffers2EXT : d->CmdBindVertexBuffers2, cb, first,
                       n, buffers, offsets, sizes, strides);
}

// ---- clip/cull distance fallback ----
// The renderer writes gl_ClipDistance (user clip planes lowered to distances) as an Output variable whatever the
// device offers; its own emulation (varyings plus a discarding fragment shader) is armed for NVIDIA only. The
// Mali-G615 driver has no shaderClipDistance: such a vertex shader hangs the GPU (VK_ERROR_DEVICE_LOST in the
// first shadow pass of character creation). A standalone ClipDistance/CullDistance Output variable becomes a
// Private one: the shader runs, the distances are dropped (no clipping by them). BONFIRE_MALI_CLIPFIX=0: off.
bool ClipFixOn() {
    static const bool on = [] {
        const char* e = std::getenv("BONFIRE_MALI_CLIPFIX");
        return !(e && *e == '0');
    }();
    return on;
}

// clip/cull: which built-ins to drop. Returns true with `out` when the module was rewritten.
bool DropClipCullOutputs(const uint32_t* code, size_t words, bool clip, bool cull, std::vector<uint32_t>& out) {
    if (words < 5 || code[0] != 0x07230203 || (!clip && !cull)) return false;
    const uint32_t version = code[1];
    std::unordered_set<uint32_t> builtinVars;
    struct Ptr {
        uint32_t storage, pointee;
    };
    std::unordered_map<uint32_t, Ptr> ptrs;
    std::unordered_map<uint32_t, uint32_t> varType, varStorage;
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        if (!len || i + len > words) return false;
        if (op == 71 && len >= 4 && code[i + 2] == 11 && ((clip && code[i + 3] == 3) || (cull && code[i + 3] == 4)))
            builtinVars.insert(code[i + 1]);
        else if (op == 32 && len >= 4) ptrs[code[i + 1]] = {code[i + 2], code[i + 3]};
        else if (op == 59 && len >= 4) varType[code[i + 2]] = code[i + 1], varStorage[code[i + 2]] = code[i + 3];
        i += len;
    }
    std::unordered_set<uint32_t> vars; // the Output variables to move
    for (uint32_t v : builtinVars)
        if (varStorage.count(v) && varStorage[v] == 3) vars.insert(v);
    if (vars.empty()) return false;
    uint32_t bound = code[3];
    std::unordered_map<uint32_t, uint32_t> privPtr; // Output pointer type -> its Private twin
    auto twin = [&](uint32_t outPtr) {
        auto it = privPtr.find(outPtr);
        if (it != privPtr.end()) return it->second;
        return privPtr[outPtr] = bound++;
    };
    for (uint32_t v : vars) twin(varType[v]);
    // Access chains off the variables (and off those chains) get Private result types.
    std::unordered_set<uint32_t> derived(vars.begin(), vars.end());
    std::unordered_map<uint32_t, uint32_t> chainType; // chain result -> new type
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        if ((op == 65 || op == 66) && len >= 4 && derived.count(code[i + 3])) {
            const auto p = ptrs.find(code[i + 1]);
            if (p == ptrs.end() || p->second.storage != 3) return false;
            chainType[code[i + 2]] = twin(code[i + 1]);
            derived.insert(code[i + 2]);
        } else if (op == 67 || op == 70) { // OpPtrAccessChain / OpInBoundsPtrAccessChain: not expected
            if (len >= 4 && derived.count(code[i + 3])) return false;
        }
        i += len;
    }
    out.clear();
    out.reserve(words + 8 * privPtr.size());
    out.insert(out.end(), code, code + 5);
    out[3] = bound;
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        if (op == 71 && len >= 4 && code[i + 2] == 11 && vars.count(code[i + 1])) { // the BuiltIn decoration
            i += len;
            continue;
        }
        if (op == 15 && version < 0x10400) { // OpEntryPoint: Private variables leave the interface (SPIR-V < 1.4)
            const size_t at = out.size();
            out.push_back(0);
            size_t k = i + 1;
            out.push_back(code[k++]); // execution model
            out.push_back(code[k++]); // entry point id
            // the name: a nul-terminated string in whole words
            while (k < i + len) {
                const uint32_t w = code[k++];
                out.push_back(w);
                if ((w >> 24) == 0) break;
            }
            for (; k < i + len; ++k)
                if (!vars.count(code[k])) out.push_back(code[k]);
            out[at] = uint32_t((out.size() - at) << 16) | 15;
            i += len;
            continue;
        }
        if (op == 59 && len >= 4 && vars.count(code[i + 2])) {
            out.insert(out.end(), code + i, code + i + len);
            out[out.size() - len + 1] = privPtr[code[i + 1]];
            out[out.size() - len + 3] = 6; // Private
            i += len;
            continue;
        }
        if ((op == 65 || op == 66) && chainType.count(code[i + 2])) {
            out.insert(out.end(), code + i, code + i + len);
            out[out.size() - len + 1] = chainType[code[i + 2]];
            i += len;
            continue;
        }
        out.insert(out.end(), code + i, code + i + len);
        if (op == 32 && len >= 4 && privPtr.count(code[i + 1])) // the Private twin right after its Output type
            out.insert(out.end(), {(4u << 16) | 32u, privPtr[code[i + 1]], 6u, code[i + 3]});
        i += len;
    }
    return true;
}

// ---- shared input/output block fallback ----
// The Arm driver (r44p1, Mali-G615) mis-compiles a shader whose input and output interface variables share one
// Block struct type (the renderer's rect/quad list passthrough tessellation evaluation shader declares gl_in[] and
// gl_PerVertex with the same gl_PerVertex type): nothing is drawn. Each such type gets a twin (same members and
// decorations) for the Output side, as glslang emits; arrays of it on the Output side get a twin array.
// Returns true with `out` when the module was rewritten.
bool SplitSharedIoBlocks(const uint32_t* code, size_t words, std::vector<uint32_t>& out) {
    if (words < 5 || code[0] != 0x07230203) return false;
    std::unordered_set<uint32_t> blocks, structs;
    std::unordered_map<uint32_t, uint32_t> arrayElem; // array type -> element type
    struct Ptr {
        uint32_t storage, type;
    };
    std::vector<Ptr> ptrs;
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        if (len == 0 || i + len > words) return false;
        const uint32_t* w = code + i;
        if (op == 71 && len >= 3 && w[2] == 2) blocks.insert(w[1]); // OpDecorate x Block
        if (op == 30) structs.insert(w[1]);
        if (op == 28 && len >= 4) arrayElem[w[1]] = w[2];
        if (op == 32 && len >= 4) ptrs.push_back({w[2], w[3]});
        i += len;
    }
    auto blockOf = [&](uint32_t t) -> uint32_t { // the Block struct of t or of an array of it
        if (blocks.count(t) && structs.count(t)) return t;
        auto a = arrayElem.find(t);
        return a != arrayElem.end() && blocks.count(a->second) && structs.count(a->second) ? a->second : 0;
    };
    std::unordered_set<uint32_t> in, outSide;
    for (const auto& p : ptrs) {
        const uint32_t b = blockOf(p.type);
        if (!b) continue;
        if (p.storage == 1) in.insert(b);       // Input
        if (p.storage == 3) outSide.insert(b);  // Output
    }
    std::unordered_map<uint32_t, uint32_t> twin; // block struct -> twin; output array -> twin array
    uint32_t bound = code[3];
    for (uint32_t b : in)
        if (outSide.count(b)) twin[b] = bound++;
    if (twin.empty()) return false;
    for (const auto& p : ptrs) {
        if (p.storage != 3 || twin.count(p.type)) continue;
        auto a = arrayElem.find(p.type);
        if (a != arrayElem.end() && twin.count(a->second) && blocks.count(a->second)) twin[p.type] = bound++;
    }
    // Safety: no whole value of a split type (loaded, built, copied) — its two sides would no longer match.
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        const uint32_t* w = code + i;
        if ((op == 61 || op == 80 || op == 81 || op == 82 || op == 44 || op == 1 || op == 83 || op == 245 ||
             op == 169 || op == 63) &&
            len >= 2 && blockOf(w[1]) && twin.count(blockOf(w[1])))
            return false;
        if (op == 63) return false; // OpCopyMemory: types not looked at, refuse
        i += len;
    }
    out.assign(code, code + 5);
    out[3] = bound;
    out.reserve(words + 64);
    for (size_t i = 5; i < words;) {
        const uint32_t op = code[i] & 0xffff, len = code[i] >> 16;
        const uint32_t* w = code + i;
        i += len;
        if (op == 32 && len >= 4 && w[2] == 3) { // OpTypePointer Output T -> T's twin
            auto t = twin.find(w[3]);
            if (t != twin.end() && (structs.count(w[3]) || arrayElem.count(w[3]))) {
                out.insert(out.end(), w, w + len);
                out[out.size() - len + 3] = t->second;
                continue;
            }
        }
        out.insert(out.end(), w, w + len);
        if ((op == 71 || op == 72) && len >= 3 && structs.count(w[1])) { // decorations: the twin gets them too
            auto t = twin.find(w[1]);
            if (t != twin.end()) {
                out.insert(out.end(), w, w + len);
                out[out.size() - len + 1] = t->second;
            }
        } else if (op == 30) { // OpTypeStruct: its twin right after
            auto t = twin.find(w[1]);
            if (t != twin.end()) {
                out.insert(out.end(), w, w + len);
                out[out.size() - len + 1] = t->second;
            }
        } else if (op == 28 && len >= 4) { // OpTypeArray of a twinned block, used by an Output pointer
            auto t = twin.find(w[1]);
            if (t != twin.end()) {
                const uint32_t e = twin.at(w[2]);
                out.insert(out.end(), w, w + len);
                out[out.size() - len + 1] = t->second;
                out[out.size() - len + 2] = e;
            }
        }
    }
    return true;
}

bool IoFixOn() {
    static const bool on = [] {
        const char* e = std::getenv("BONFIRE_MALI_IOFIX");
        return !(e && *e == '0');
    }();
    return on;
}

VKAPI_ATTR VkResult VKAPI_CALL CreateShaderModule(VkDevice device, const VkShaderModuleCreateInfo* ci,
                                                  const VkAllocationCallbacks* alloc, VkShaderModule* out) {
    DeviceData* d = FindDevice(device);
    std::vector<uint32_t> fixed;
    VkShaderModuleCreateInfo copy = *ci;
    if (IoFixOn() && SplitSharedIoBlocks(ci->pCode, ci->codeSize / 4, fixed)) {
        copy.pCode = fixed.data();
        copy.codeSize = fixed.size() * 4;
        if (d->ioFixed.fetch_add(1, std::memory_order_relaxed) == 0)
            Log("I/O block fallback: a Block type shared by input and output variables split in two (first "
                "shader; the Arm driver draws nothing with it: rect/quad list passes)");
    }
    std::vector<uint32_t> noClip;
    if (ClipFixOn() && DropClipCullOutputs(copy.pCode, copy.codeSize / 4, !d->clipDistanceOk, !d->cullDistanceOk, noClip)) {
        fixed = std::move(noClip);
        copy.pCode = fixed.data();
        copy.codeSize = fixed.size() * 4;
        const uint32_t n = d->clipDropped.fetch_add(1, std::memory_order_relaxed);
        if (n == 0)
            Log("clip distance fallback: gl_ClipDistance/gl_CullDistance outputs made private (no "
                "shaderClipDistance/shaderCullDistance on this driver: the GPU hangs on them); first shader");
    }
    uint64_t hash = 0;
    if (CompileGuard::Get().On()) {
        hash = Fnv(ci->pCode, ci->codeSize);
        CompileGuard::Get().NoteModule(hash, copy.pCode, copy.codeSize); // what the driver gets
    }
    const VkResult r = d->CreateShaderModule(device, &copy, alloc, out);
    static const char* spvDir = std::getenv("BONFIRE_MALI_SPV_DIR"); // diagnosis: every module as given
    if (spvDir && r == VK_SUCCESS) {
        char path[512];
        std::snprintf(path, sizeof(path), "%s/m%p%s.spv", spvDir, (void*)*out, fixed.empty() ? "" : "_orig");
        if (FILE* f = std::fopen(path, "wb")) {
            std::fwrite(ci->pCode, 1, ci->codeSize, f);
            std::fclose(f);
        }
    }
    if (r == VK_SUCCESS) {
        auto refl = ReflectSpirv(ci->pCode, ci->codeSize / 4);
        const uint32_t caps = SpirvCaps(ci->pCode, ci->codeSize / 4);
        std::lock_guard l(d->mtx);
        d->modules[*out] = std::move(refl);
        d->moduleCaps[*out] = caps;
        if (CompileGuard::Get().On()) d->moduleHash[*out] = hash;
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyShaderModule(VkDevice device, VkShaderModule m, const VkAllocationCallbacks* a) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        d->modules.erase(m);
        d->moduleCaps.erase(m);
        d->moduleHash.erase(m);
    }
    d->DestroyShaderModule(device, m, a);
}

// Caller holds d->mtx.
void NoteStageLocked(DeviceData* d, VkPipelineLayout layout, const VkPipelineShaderStageCreateInfo& stage) {
    auto pl = d->pipelineLayouts.find(layout);
    if (pl == d->pipelineLayouts.end()) return;
    std::vector<ReflEntry> inlineRefl;
    const std::vector<ReflEntry>* refl = nullptr;
    if (stage.module) {
        auto it = d->modules.find(stage.module);
        if (it != d->modules.end()) refl = &it->second;
    } else if (auto* sm = FindInChain<const VkShaderModuleCreateInfo>(stage.pNext, VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO)) {
        inlineRefl = ReflectSpirv(sm->pCode, sm->codeSize / 4);
        refl = &inlineRefl;
        std::vector<uint32_t> probe;
        if (IoFixOn() && SplitSharedIoBlocks(sm->pCode, sm->codeSize / 4, probe) && !d->warnedInlineIo.exchange(true))
            Log("I/O block fallback: WARNING an inline (module-less) stage shares a block type: not rewritten");
    }
    if (!refl) return;
    for (const auto& e : *refl) {
        if (e.set >= pl->second.size()) continue;
        auto li = d->layouts.find(pl->second[e.set]);
        if (li != d->layouts.end()) li->second.images.emplace(e.binding, e.info);
    }
}

// Appends the hash of a stage's shader to a compile guard id.
void AddStageId(DeviceData* d, const VkPipelineShaderStageCreateInfo& stage, std::string& id) {
    uint64_t h = 0;
    if (stage.module) {
        std::lock_guard l(d->mtx);
        auto it = d->moduleHash.find(stage.module);
        if (it != d->moduleHash.end()) h = it->second;
    } else if (auto* sm = FindInChain<const VkShaderModuleCreateInfo>(stage.pNext, VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO)) {
        h = Fnv(sm->pCode, sm->codeSize);
        CompileGuard::Get().NoteModule(h, sm->pCode, sm->codeSize);
    }
    char t[40];
    std::snprintf(t, sizeof(t), " %x:%016llx", stage.stage, static_cast<unsigned long long>(h));
    id += t;
}

VkResult CreateGuardedGraphics(DeviceData* d, VkDevice device, VkPipelineCache cache, const VkGraphicsPipelineCreateInfo& ci,
                               const VkAllocationCallbacks* alloc, VkPipeline* out) {
    const auto* pr = FindInChain<const VkPipelineRenderingCreateInfo>(ci.pNext, VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO);
    uint64_t state = Fnv(&ci.stageCount, sizeof(ci.stageCount));
    if (ci.pInputAssemblyState) state = Fnv(&ci.pInputAssemblyState->topology, sizeof(VkPrimitiveTopology), state);
    if (ci.pMultisampleState) state = Fnv(&ci.pMultisampleState->rasterizationSamples, sizeof(VkSampleCountFlagBits), state);
    if (pr) {
        if (pr->pColorAttachmentFormats) state = Fnv(pr->pColorAttachmentFormats, pr->colorAttachmentCount * sizeof(VkFormat), state);
        state = Fnv(&pr->depthAttachmentFormat, sizeof(VkFormat), state);
    }
    char head[24];
    std::snprintf(head, sizeof(head), "g%016llx", static_cast<unsigned long long>(state));
    std::string id = head;
    for (uint32_t s = 0; s < ci.stageCount; ++s) AddStageId(d, ci.pStages[s], id);

    CompileGuard& guard = CompileGuard::Get();
    const uint32_t deaths = guard.Deaths(id);
    VkGraphicsPipelineCreateInfo safe = ci;
    std::vector<VkPipelineShaderStageCreateInfo> stages;
    if (deaths >= 2) {
        // VkPipelineCreateFlags2 in the chain would replace these flags; the DS3 renderer does not use it.
        safe.flags |= VK_PIPELINE_CREATE_DISABLE_OPTIMIZATION_BIT;
        cache = VK_NULL_HANDLE;
        if (deaths >= 3) {
            for (uint32_t s = 0; s < ci.stageCount; ++s)
                if (ci.pStages[s].stage != VK_SHADER_STAGE_FRAGMENT_BIT) stages.push_back(ci.pStages[s]);
            safe.stageCount = static_cast<uint32_t>(stages.size());
            safe.pStages = stages.data();
        }
        Log("compile guard: %s killed the driver %u times: compiled without %s", id.c_str(), deaths,
            deaths >= 3 ? "the fragment shader" : "optimizations");
    }
    return guard.Run(id, deaths < 2, [&] { return d->CreateGraphicsPipelines(device, cache, 1, &safe, alloc, out); });
}

VKAPI_ATTR VkResult VKAPI_CALL CreateGraphicsPipelines(VkDevice device, VkPipelineCache cache, uint32_t n,
                                                       const VkGraphicsPipelineCreateInfo* cis,
                                                       const VkAllocationCallbacks* alloc, VkPipeline* out) {
    DeviceData* d = FindDevice(device);
    Unlinker un;
    for (uint32_t i = 0; i < n; ++i) {
        const auto* vis = cis[i].pVertexInputState;
        if (vis) {
            struct DivState {
                VkStructureType sType;
                const void* pNext;
                uint32_t count;
                const VkVertexInputBindingDivisorDescriptionEXT* divisors;
            };
            if (auto* ds = FindInChain<const DivState>(vis->pNext, kStDivisorState)) {
                for (uint32_t k = 0; k < ds->count; ++k) {
                    if (ds->divisors[k].divisor == 1) continue;
                    d->divisorOther.fetch_add(1, std::memory_order_relaxed);
                    if (!d->warnedDivisor.exchange(true))
                        Log("WARNING: vertex binding %u uses instance divisor %u: approximated as 1 (no "
                            "VK_EXT_vertex_attribute_divisor on this driver); further cases only counted",
                            ds->divisors[k].binding, ds->divisors[k].divisor);
                }
                static const uint32_t kStrip[] = {kStDivisorState};
                un.Strip(vis, kStrip);
            }
        }
    }
    {
        std::lock_guard l(d->mtx);
        for (uint32_t i = 0; i < n; ++i)
            for (uint32_t s = 0; s < cis[i].stageCount; ++s) NoteStageLocked(d, cis[i].layout, cis[i].pStages[s]);
    }
    VkResult r = VK_SUCCESS;
    if (CompileGuard::Get().On()) {
        for (uint32_t i = 0; i < n; ++i) {
            out[i] = VK_NULL_HANDLE;
            const VkResult one = CreateGuardedGraphics(d, device, cache, cis[i], alloc, &out[i]);
            if (one != VK_SUCCESS) r = one;
        }
    } else {
        r = d->CreateGraphicsPipelines(device, cache, n, cis, alloc, out);
    }
    for (uint32_t i = 0; i < n; ++i) {
        const bool failed = r != VK_SUCCESS || out[i] == VK_NULL_HANDLE;
        if (failed) d->pipelinesFailed.fetch_add(1, std::memory_order_relaxed);
        else d->pipelinesMade.fetch_add(1, std::memory_order_relaxed);
        if (!failed && DrawMarks()) {
            uint32_t st = 0;
            for (uint32_t k = 0; k < cis[i].stageCount; ++k) st |= cis[i].pStages[k].stage;
            const auto* pr = FindInChain<const VkPipelineRenderingCreateInfo>(
                cis[i].pNext, VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO);
            std::string vi;
            if (const auto* v = cis[i].pVertexInputState) {
                char t[96];
                for (uint32_t k = 0; k < v->vertexBindingDescriptionCount; ++k) {
                    std::snprintf(t, sizeof(t), " b%u:stride %u rate %d", v->pVertexBindingDescriptions[k].binding,
                                  v->pVertexBindingDescriptions[k].stride, v->pVertexBindingDescriptions[k].inputRate);
                    vi += t;
                }
                for (uint32_t k = 0; k < v->vertexAttributeDescriptionCount; ++k) {
                    const auto& a = v->pVertexAttributeDescriptions[k];
                    std::snprintf(t, sizeof(t), " a%u:b%u fmt %u +%u", a.location, a.binding, a.format, a.offset);
                    vi += t;
                }
            }
            for (uint32_t k = 0; k < cis[i].stageCount; ++k) {
                char t[64];
                std::snprintf(t, sizeof(t), " module[0x%x] %p", cis[i].pStages[k].stage, (void*)cis[i].pStages[k].module);
                vi += t;
            }
            char desc[1024];
            std::snprintf(desc, sizeof(desc), "(stages 0x%x, topology %d, colours %u fmt0 %u, depth %u, depth clamp %u, bias %u;%s)",
                          st, cis[i].pInputAssemblyState ? (int)cis[i].pInputAssemblyState->topology : -1,
                          pr ? pr->colorAttachmentCount : 0u,
                          pr && pr->colorAttachmentCount && pr->pColorAttachmentFormats ? pr->pColorAttachmentFormats[0] : 0u,
                          pr ? pr->depthAttachmentFormat : 0u,
                          cis[i].pRasterizationState ? cis[i].pRasterizationState->depthClampEnable : 0u,
                          cis[i].pRasterizationState ? cis[i].pRasterizationState->depthBiasEnable : 0u, vi.c_str());
            std::lock_guard l(d->mtx);
            d->pipelineDesc[out[i]] = desc;
        }
        if (!failed && !(Trace() && d->pipelinesTraced.fetch_add(1, std::memory_order_relaxed) < 400)) continue;
        if (failed && d->pipelinesFailed.load(std::memory_order_relaxed) > 40) continue;
        uint32_t stages = 0, caps = 0;
        std::string mods;
        {
            std::lock_guard l(d->mtx);
            for (uint32_t k = 0; k < cis[i].stageCount; ++k) {
                stages |= cis[i].pStages[k].stage;
                char m[48];
                std::snprintf(m, sizeof(m), " %x:%p", cis[i].pStages[k].stage, (void*)cis[i].pStages[k].module);
                mods += m;
                auto it = d->moduleCaps.find(cis[i].pStages[k].module);
                if (it != d->moduleCaps.end()) caps |= it->second;
            }
        }
        const auto* ia = cis[i].pInputAssemblyState;
        const auto* ms = cis[i].pMultisampleState;
        const auto* rs = cis[i].pRasterizationState;
        uint32_t nColor = 0, fmt0 = 0, depthFmt = 0;
        if (auto* pr = FindInChain<const VkPipelineRenderingCreateInfo>(cis[i].pNext,
                                                                         VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO)) {
            nColor = pr->colorAttachmentCount;
            fmt0 = nColor && pr->pColorAttachmentFormats ? pr->pColorAttachmentFormats[0] : 0;
            depthFmt = pr->depthAttachmentFormat;
        }
        Log("pipeline %p %s (result %d): stages 0x%x, topology %d, patch %u, samples %u, raster discard %u, polygon %d, "
            "colors %u fmt0 %u depth %u, caps%s%s%s%s, renderPass %p, modules%s, cull %d front %d",
            failed ? nullptr : (void*)out[i], failed ? "FAILED" : "made", static_cast<int>(r), stages, ia ? static_cast<int>(ia->topology) : -1,
            cis[i].pTessellationState ? cis[i].pTessellationState->patchControlPoints : 0u,
            ms ? static_cast<uint32_t>(ms->rasterizationSamples) : 0u, rs ? rs->rasterizerDiscardEnable : 0u,
            rs ? static_cast<int>(rs->polygonMode) : -1, nColor, fmt0, depthFmt, caps & kCapClip ? " clip" : "",
            caps & kCapCull ? " cull" : "", caps & kCapTess ? " tess" : "", caps & kCapGeom ? " geom" : "",
            reinterpret_cast<void*>(cis[i].renderPass), mods.c_str(), rs ? (int)rs->cullMode : -1,
            rs ? (int)rs->frontFace : -1);
    }
    return r;
}

VKAPI_ATTR VkResult VKAPI_CALL CreateComputePipelines(VkDevice device, VkPipelineCache cache, uint32_t n,
                                                      const VkComputePipelineCreateInfo* cis,
                                                      const VkAllocationCallbacks* alloc, VkPipeline* out) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        for (uint32_t i = 0; i < n; ++i) NoteStageLocked(d, cis[i].layout, cis[i].stage);
    }
    CompileGuard& guard = CompileGuard::Get();
    if (!guard.On()) return d->CreateComputePipelines(device, cache, n, cis, alloc, out);
    VkResult r = VK_SUCCESS;
    for (uint32_t i = 0; i < n; ++i) {
        std::string id = "c";
        AddStageId(d, cis[i].stage, id);
        const uint32_t deaths = guard.Deaths(id);
        VkComputePipelineCreateInfo safe = cis[i];
        if (deaths >= 2) {
            safe.flags |= VK_PIPELINE_CREATE_DISABLE_OPTIMIZATION_BIT;
            Log("compile guard: %s killed the driver %u times: compiled without optimizations", id.c_str(), deaths);
        }
        out[i] = VK_NULL_HANDLE;
        const VkResult one = guard.Run(id, deaths < 2, [&] {
            return d->CreateComputePipelines(device, deaths >= 2 ? VK_NULL_HANDLE : cache, 1, &safe, alloc, &out[i]);
        });
        if (one != VK_SUCCESS) r = one;
    }
    return r;
}

VKAPI_ATTR VkResult VKAPI_CALL AllocateCommandBuffers(VkDevice device, const VkCommandBufferAllocateInfo* ai,
                                                      VkCommandBuffer* cbs) {
    DeviceData* d = FindDevice(device);
    const VkResult r = d->AllocateCommandBuffers(device, ai, cbs);
    if (r == VK_SUCCESS) {
        std::lock_guard l(d->mtx);
        for (uint32_t i = 0; i < ai->commandBufferCount; ++i) d->cbs[cbs[i]].cmdPool = ai->commandPool;
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL FreeCommandBuffers(VkDevice device, VkCommandPool pool, uint32_t n, const VkCommandBuffer* cbs) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        for (uint32_t i = 0; i < n; ++i) {
            auto it = d->cbs.find(cbs[i]);
            if (it == d->cbs.end()) continue;
            RecycleLocked(d, it->second);
            d->cbs.erase(it);
        }
    }
    d->FreeCommandBuffers(device, pool, n, cbs);
}

// BONFIRE_MALI_MAX_ANISO=<n>: samplers' anisotropy capped at n (1: off), a test of texture bandwidth.
VKAPI_ATTR VkResult VKAPI_CALL CreateSamplerCapped(VkDevice device, const VkSamplerCreateInfo* ci,
                                                   const VkAllocationCallbacks* alloc, VkSampler* out) {
    DeviceData* d = FindDevice(device);
    static const float cap = [] {
        const char* e = std::getenv("BONFIRE_MALI_MAX_ANISO");
        return e && *e ? std::max(1.0f, float(std::atof(e))) : 0.0f;
    }();
    VkSamplerCreateInfo c = *ci;
    if (cap > 0 && c.anisotropyEnable && c.maxAnisotropy > cap) {
        c.maxAnisotropy = cap;
        if (cap <= 1.0f) c.anisotropyEnable = VK_FALSE;
    }
    return d->CreateSampler(device, &c, alloc, out);
}

// ---- GPU time per pass (diagnosis) ----
// BONFIRE_MALI_GPUTIME=1: timestamps around each dynamic rendering pass, dispatch, copy, clear and fill (the
// points of the GPU marks), per command buffer. For 2 s in every 12, each submission is waited for and its spans
// summed by kind; at the end of the window the kinds that took the most GPU time are logged (ms per second).
bool GpuTime() {
    static const bool on = [] {
        const char* e = std::getenv("BONFIRE_MALI_GPUTIME");
        return e && *e == '1';
    }();
    return on;
}

constexpr uint32_t kTsPerCb = 4096;

std::string SpanLabel(const char* text) {
    std::string s(text);
    if (s.rfind("pass ", 0) == 0) {
        const size_t v = s.find(" (view0");
        const bool depth = s.find("depth view 0x0") == std::string::npos;
        return s.substr(0, v) + (depth ? " + depth" : "");
    }
    if (s.rfind("dispatch", 0) == 0) {
        const size_t p = s.find("pipeline ");
        const size_t sp = s.find(' ', 9);
        return s.substr(0, sp) + (p != std::string::npos ? " " + s.substr(p) : std::string());
    }
    const size_t comma = s.find(',');
    if (comma != std::string::npos) s.resize(comma);
    std::string out;
    for (size_t i = 0; i < s.size();) {
        if (s[i] == '0' && i + 1 < s.size() && s[i + 1] == 'x') {
            out += '*';
            i += 2;
            while (i < s.size() && std::isxdigit(static_cast<unsigned char>(s[i]))) ++i;
        } else {
            out += s[i++];
        }
    }
    return out;
}

// Caller holds no lock.
void TimeSpan(DeviceData* d, VkCommandBuffer cb, const char* text) {
    const bool before = std::strncmp(text, "before ", 7) == 0;
    const bool after = std::strncmp(text, "after", 5) == 0;
    if (!before && !after) return;
    uint32_t idx;
    VkQueryPool pool;
    {
        std::lock_guard l(d->mtx);
        auto& st = d->cbs[cb];
        if (!st.tsPool || st.tsUsed + 1 > kTsPerCb) return;
        if (before) {
            st.spans.push_back({SpanLabel(text + 7), st.tsUsed, UINT32_MAX});
        } else {
            auto it = std::find_if(st.spans.rbegin(), st.spans.rend(), [](const TsSpan& s) { return s.end == UINT32_MAX; });
            if (it == st.spans.rend()) return;
            it->end = st.tsUsed;
        }
        idx = st.tsUsed++;
        pool = st.tsPool;
    }
    d->CmdWriteTimestamp(cb, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, idx);
}

void TimeBegin(DeviceData* d, VkCommandBuffer cb) { // after vkBeginCommandBuffer
    if (!GpuTime()) return;
    VkQueryPool pool;
    {
        std::lock_guard l(d->mtx);
        auto& st = d->cbs[cb];
        if (!st.tsPool) {
            VkQueryPoolCreateInfo qi{VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, nullptr, 0, VK_QUERY_TYPE_TIMESTAMP, kTsPerCb};
            if (d->CreateQueryPool(d->device, &qi, nullptr, &st.tsPool) != VK_SUCCESS) st.tsPool = VK_NULL_HANDLE;
        }
        st.tsUsed = 0;
        st.spans.clear();
        pool = st.tsPool;
        if (!pool) return;
        st.spans.push_back({"(whole command buffer)", 0, UINT32_MAX});
        st.tsUsed = 1;
    }
    d->CmdResetQueryPool(cb, pool, 0, kTsPerCb);
    d->CmdWriteTimestamp(cb, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, 0);
}

void TimeEnd(DeviceData* d, VkCommandBuffer cb) { // before vkEndCommandBuffer
    if (!GpuTime()) return;
    uint32_t idx;
    VkQueryPool pool;
    {
        std::lock_guard l(d->mtx);
        auto& st = d->cbs[cb];
        if (!st.tsPool || st.spans.empty() || st.tsUsed >= kTsPerCb) return;
        st.spans.front().end = idx = st.tsUsed++;
        pool = st.tsPool;
    }
    d->CmdWriteTimestamp(cb, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, idx);
}

void TimeAfterSubmit(DeviceData* d, VkQueue queue, const std::vector<VkCommandBuffer>& cbs) {
    if (!GpuTime()) return;
    using Clock = std::chrono::steady_clock;
    static const Clock::time_point start = Clock::now();
    const double t = std::chrono::duration<double>(Clock::now() - start).count();
    const double phase = std::fmod(t, 12.0);
    std::lock_guard l(d->tsMtx);
    if (phase >= 2.0 || t < 12.0) {
        if (!d->tsAgg.empty()) {
            const double secs = d->tsWindowEnd - d->tsWindowStart;
            std::vector<std::pair<std::string, std::pair<double, uint64_t>>> v(d->tsAgg.begin(), d->tsAgg.end());
            std::sort(v.begin(), v.end(), [](auto& a, auto& b) { return a.second.first > b.second.first; });
            Log("GPU time over %.2f s (ms of GPU per second; count per second):", secs);
            for (size_t i = 0; i < v.size() && i < 40; ++i)
                Log("  %8.1f ms/s  %6.1f/s  %s", v[i].second.first / secs, v[i].second.second / secs, v[i].first.c_str());
            d->tsAgg.clear();
            // The order of the command buffer with the most G-buffer pass time (runs of one kind folded).
            std::string seq;
            std::string last;
            uint32_t run = 0;
            auto flush = [&] {
                if (!run) return;
                char t[16] = "";
                if (run > 1) std::snprintf(t, sizeof(t), " x%u", run);
                seq += last + t + " | ";
            };
            for (const TsSpan& sp : d->tsBiggest) {
                if (sp.label == "(whole command buffer)") continue;
                if (sp.label == last) {
                    ++run;
                    continue;
                }
                flush();
                last = sp.label, run = 1;
            }
            flush();
            for (size_t at = 0; at < seq.size(); at += 900) Log("  order: %s", seq.substr(at, 900).c_str());
            d->tsBiggest.clear();
            d->tsBiggestMs = 0;
        }
        return;
    }
    if (d->tsAgg.empty()) d->tsWindowStart = t;
    d->tsWindowEnd = t;
    d->QueueWaitIdle(queue);
    std::vector<uint64_t> ts(kTsPerCb);
    for (VkCommandBuffer cb : cbs) {
        std::vector<TsSpan> spans;
        VkQueryPool pool;
        uint32_t used;
        {
            std::lock_guard l2(d->mtx);
            auto it = d->cbs.find(cb);
            if (it == d->cbs.end() || !it->second.tsPool) continue;
            spans = it->second.spans;
            pool = it->second.tsPool;
            used = it->second.tsUsed;
        }
        if (!used) continue;
        if (d->GetQueryPoolResults(d->device, pool, 0, used, used * 8, ts.data(), 8,
                                   VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WAIT_BIT) != VK_SUCCESS)
            continue;
        double passMs = 0;
        for (const TsSpan& s : spans) {
            if (s.end == UINT32_MAX || s.end >= used) continue;
            const double ms = double(ts[s.end] - ts[s.begin]) * d->tsPeriodNs * 1e-6;
            if (s.label.rfind("pass 640x360, 5", 0) == 0) passMs += ms;
            auto& a = d->tsAgg[s.label];
            a.first += ms;
            a.second += 1;
        }
        if (passMs > d->tsBiggestMs) d->tsBiggestMs = passMs, d->tsBiggest = spans;
    }
}

// ---- GPU marks (diagnosis) ----
// BONFIRE_MALI_MARKS=1: around every copy, clear, fill, blit, dispatch and dynamic rendering pass the layer records
// a full barrier and a vkCmdFillBuffer of a sequence number into a host-visible buffer; at a device loss (a submit
// refused with VK_ERROR_DEVICE_LOST) it prints the last mark the GPU wrote and the commands recorded after it.
// Slow (a barrier per command): only to locate a GPU fault or hang.
bool Marks() {
    static const bool on = [] {
        const char* e = std::getenv("BONFIRE_MALI_MARKS");
        return e && (*e == '1' || *e == '2');
    }();
    return on;
}

void MarksInit(DeviceData* d) {
    VkBufferCreateInfo bci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, nullptr, 0, 256, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                           VK_SHARING_MODE_EXCLUSIVE};
    if (d->CreateBuffer(d->device, &bci, nullptr, &d->markBuf) != VK_SUCCESS) return;
    VkMemoryRequirements req;
    d->GetBufferMemoryRequirements(d->device, d->markBuf, &req);
    VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, req.size,
                             PickMemoryType(d, d->physical, req.memoryTypeBits,
                                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)};
    void* p = nullptr;
    if (d->AllocateMemory(d->device, &mai, nullptr, &d->markMem) != VK_SUCCESS ||
        d->BindBufferMemory(d->device, d->markBuf, d->markMem, 0) != VK_SUCCESS ||
        d->MapMemory(d->device, d->markMem, 0, VK_WHOLE_SIZE, 0, &p) != VK_SUCCESS) {
        d->markBuf = VK_NULL_HANDLE;
        return;
    }
    d->markPtr = static_cast<volatile uint32_t*>(p);
    *d->markPtr = 0;
    d->markText.assign(8192, std::string());
    Log("marks: on (a barrier and a buffer fill around each copy, clear, dispatch and pass)");
}

void Mark(DeviceData* d, VkCommandBuffer cb, const char* fmt, ...) {
    if (!(Marks() && d->markBuf) && !GpuTime()) return;
    char text[1536];
    va_list ap;
    va_start(ap, fmt);
    std::vsnprintf(text, sizeof(text), fmt, ap);
    va_end(ap);
    if (GpuTime()) TimeSpan(d, cb, text);
    if (!Marks() || !d->markBuf) return;
    uint32_t seq;
    {
        std::lock_guard l(d->markMtx);
        seq = ++d->markSeq;
        d->markText[seq % d->markText.size()] = text;
    }
    VkMemoryBarrier mb{VK_STRUCTURE_TYPE_MEMORY_BARRIER, nullptr, VK_ACCESS_MEMORY_WRITE_BIT,
                       VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT};
    d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &mb, 0,
                          nullptr, 0, nullptr);
    d->CmdFillBuffer(cb, d->markBuf, 0, 4, seq);
}

void MarksReportLost(DeviceData* d) {
    if (!Marks() || !d->markPtr || d->markReported.exchange(true)) return;
    const uint32_t last = *d->markPtr;
    std::lock_guard l(d->markMtx);
    Log("marks: DEVICE LOST: the GPU wrote mark %u of %u recorded", last, d->markSeq);
    for (uint32_t s = last > 3 ? last - 3 : 1; s <= last + 8 && s <= d->markSeq; ++s)
        Log("marks: %s %u: %s", s < last ? "done" : (s == last ? "LAST" : "next"), s,
            d->markText[s % d->markText.size()].c_str());
}

VKAPI_ATTR void VKAPI_CALL CmdCopyBuffer(VkCommandBuffer cb, VkBuffer src, VkBuffer dst, uint32_t n,
                                         const VkBufferCopy* r) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before copy buffer %p -> %p, %u regions, first %llu bytes", (void*)src, (void*)dst, n,
         n ? (unsigned long long)r[0].size : 0ull);
    d->CmdCopyBuffer(cb, src, dst, n, r);
    Mark(d, cb, "after copy buffer");
}
VKAPI_ATTR void VKAPI_CALL CmdCopyBuffer2(VkCommandBuffer cb, const VkCopyBufferInfo2* i) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before copy buffer2 %p -> %p, %u regions", (void*)i->srcBuffer, (void*)i->dstBuffer, i->regionCount);
    (d->CmdCopyBuffer2 ? d->CmdCopyBuffer2 : d->CmdCopyBuffer2KHR)(cb, i);
    Mark(d, cb, "after copy buffer2");
}
VKAPI_ATTR void VKAPI_CALL CmdCopyImage2(VkCommandBuffer cb, const VkCopyImageInfo2* i) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before copy image2 %p -> %p, %u regions", (void*)i->srcImage, (void*)i->dstImage, i->regionCount);
    (d->CmdCopyImage2 ? d->CmdCopyImage2 : d->CmdCopyImage2KHR)(cb, i);
    Mark(d, cb, "after copy image2");
}
VKAPI_ATTR void VKAPI_CALL CmdCopyImageToBuffer2(VkCommandBuffer cb, const VkCopyImageToBufferInfo2* i) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before copy image2 %p -> buffer %p, %u regions", (void*)i->srcImage, (void*)i->dstBuffer,
         i->regionCount);
    (d->CmdCopyImageToBuffer2 ? d->CmdCopyImageToBuffer2 : d->CmdCopyImageToBuffer2KHR)(cb, i);
    Mark(d, cb, "after copy image to buffer2");
}
VKAPI_ATTR void VKAPI_CALL CmdClearColorImage(VkCommandBuffer cb, VkImage image, VkImageLayout layout,
                                              const VkClearColorValue* c, uint32_t n, const VkImageSubresourceRange* r) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before clear colour image %p layout %d", (void*)image, layout);
    d->CmdClearColorImage(cb, image, layout, c, n, r);
    Mark(d, cb, "after clear colour image");
}
VKAPI_ATTR void VKAPI_CALL CmdClearDepthStencilImage(VkCommandBuffer cb, VkImage image, VkImageLayout layout,
                                                     const VkClearDepthStencilValue* c, uint32_t n,
                                                     const VkImageSubresourceRange* r) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before clear depth image %p layout %d aspect 0x%x", (void*)image, layout, n ? r[0].aspectMask : 0u);
    d->CmdClearDepthStencilImage(cb, image, layout, c, n, r);
    Mark(d, cb, "after clear depth image");
}
VKAPI_ATTR void VKAPI_CALL CmdFillBuffer(VkCommandBuffer cb, VkBuffer b, VkDeviceSize off, VkDeviceSize size,
                                         uint32_t v) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before fill buffer %p +%llu size %lld", (void*)b, (unsigned long long)off, (long long)size);
    d->CmdFillBuffer(cb, b, off, size, v);
    Mark(d, cb, "after fill buffer");
}
VKAPI_ATTR void VKAPI_CALL CmdUpdateBuffer(VkCommandBuffer cb, VkBuffer b, VkDeviceSize off, VkDeviceSize size,
                                           const void* p) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before update buffer %p +%llu size %llu", (void*)b, (unsigned long long)off, (unsigned long long)size);
    d->CmdUpdateBuffer(cb, b, off, size, p);
    Mark(d, cb, "after update buffer");
}
VKAPI_ATTR void VKAPI_CALL CmdBlitImage(VkCommandBuffer cb, VkImage src, VkImageLayout sl, VkImage dst,
                                        VkImageLayout dl, uint32_t n, const VkImageBlit* r, VkFilter f) {
    DeviceData* d = FindDevice(cb);
    Mark(d, cb, "before blit %p -> %p", (void*)src, (void*)dst);
    d->CmdBlitImage(cb, src, sl, dst, dl, n, r, f);
    Mark(d, cb, "after blit");
}
VKAPI_ATTR void VKAPI_CALL CmdDispatchMarked(VkCommandBuffer cb, uint32_t x, uint32_t y, uint32_t z) {
    DeviceData* d = FindDevice(cb);
    VkPipeline p;
    {
        std::lock_guard l(d->mtx);
        p = d->cbs[cb].computePipeline;
    }
    Mark(d, cb, "before dispatch %ux%ux%u pipeline %p", x, y, z, (void*)p);
    d->CmdDispatch(cb, x, y, z);
    Mark(d, cb, "after dispatch");
}
VKAPI_ATTR void VKAPI_CALL CmdDispatchIndirect(VkCommandBuffer cb, VkBuffer b, VkDeviceSize off) {
    DeviceData* d = FindDevice(cb);
    VkPipeline p;
    {
        std::lock_guard l(d->mtx);
        p = d->cbs[cb].computePipeline;
    }
    Mark(d, cb, "before dispatch indirect %p +%llu pipeline %p", (void*)b, (unsigned long long)off, (void*)p);
    d->CmdDispatchIndirect(cb, b, off);
    Mark(d, cb, "after dispatch indirect");
}

// BONFIRE_MALI_MARKS=2: also a mark after every draw. A dynamic rendering pass is ended after the draw and begun
// again with its attachments loaded (the dynamic state is the command buffer's and stays).
bool DrawMarks() {
    static const bool on = [] {
        const char* e = std::getenv("BONFIRE_MALI_MARKS");
        return e && *e == '2';
    }();
    return on;
}

struct PassCopy {
    VkRenderingInfo info{};
    std::vector<VkRenderingAttachmentInfo> colors;
    VkRenderingAttachmentInfo depth{}, stencil{};
    bool active = false;
};

// Caller: inside the pass (not suspending/resuming chains: those are left whole).
void DrawMark(DeviceData* d, VkCommandBuffer cb, const char* what, uint32_t a, uint32_t b) {
    if (!DrawMarks() || !d->markBuf) return;
    PassCopy pc;
    VkPipeline pipe;
    {
        std::lock_guard l(d->mtx);
        auto& st = d->cbs[cb];
        if (!st.pass || !st.pass->active) return;
        pc = *st.pass;
        pipe = st.graphicsPipeline;
    }
    std::string desc;
    {
        std::lock_guard l(d->mtx);
        auto it = d->pipelineDesc.find(pipe);
        if (it != d->pipelineDesc.end()) desc = it->second;
    }
    d->CmdEndRendering(cb);
    Mark(d, cb, "after %s %u x%u, pipeline %p %s", what, a, b, (void*)pipe, desc.c_str());
    for (auto& c : pc.colors)
        if (c.loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR || c.loadOp == VK_ATTACHMENT_LOAD_OP_DONT_CARE)
            c.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
    for (auto* x : {&pc.depth, &pc.stencil})
        if (x->loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR || x->loadOp == VK_ATTACHMENT_LOAD_OP_DONT_CARE)
            x->loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
    pc.info.pColorAttachments = pc.colors.data();
    if (pc.info.pDepthAttachment) pc.info.pDepthAttachment = &pc.depth;
    if (pc.info.pStencilAttachment) pc.info.pStencilAttachment = &pc.stencil;
    d->CmdBeginRendering(cb, &pc.info);
    {
        std::lock_guard l(d->mtx);
        *d->cbs[cb].pass = pc; // the loads stay for the following draws
        auto& p = *d->cbs[cb].pass;
        p.info.pColorAttachments = p.colors.data();
        if (p.info.pDepthAttachment) p.info.pDepthAttachment = &p.depth;
        if (p.info.pStencilAttachment) p.info.pStencilAttachment = &p.stencil;
    }
}

void DrawMarksPassBegin(DeviceData* d, VkCommandBuffer cb, const VkRenderingInfo* ri) {
    if (!DrawMarks()) return;
    std::lock_guard l(d->mtx);
    auto& st = d->cbs[cb];
    if (!st.pass) st.pass = std::make_shared<PassCopy>();
    PassCopy& p = *st.pass;
    p.active = !(ri->flags & (VK_RENDERING_SUSPENDING_BIT | VK_RENDERING_RESUMING_BIT)) && !ri->pNext;
    p.info = *ri;
    p.colors.assign(ri->pColorAttachments, ri->pColorAttachments + ri->colorAttachmentCount);
    p.info.pColorAttachments = p.colors.data();
    if (ri->pDepthAttachment) p.depth = *ri->pDepthAttachment, p.info.pDepthAttachment = &p.depth;
    if (ri->pStencilAttachment) p.stencil = *ri->pStencilAttachment, p.info.pStencilAttachment = &p.stencil;
}
void DrawMarksPassEnd(DeviceData* d, VkCommandBuffer cb) {
    if (!DrawMarks()) return;
    std::lock_guard l(d->mtx);
    auto& st = d->cbs[cb];
    if (st.pass) st.pass->active = false;
}

VKAPI_ATTR void VKAPI_CALL CmdBindIndexBuffer(VkCommandBuffer cb, VkBuffer b, VkDeviceSize o, VkIndexType t) {
    DeviceData* d = FindDevice(cb);
    {
        std::lock_guard l(d->mtx);
        auto& st = d->cbs[cb];
        st.indexBuffer = b, st.indexOffset = o, st.indexType = t;
    }
    d->CmdBindIndexBuffer(cb, b, o, t);
}

VKAPI_ATTR void VKAPI_CALL CmdDraw(VkCommandBuffer cb, uint32_t v, uint32_t i, uint32_t fv, uint32_t fi) {
    DeviceData* d = FindDevice(cb);
    d->CmdDraw(cb, v, i, fv, fi);
    DrawMark(d, cb, "draw", v, i);
}
VKAPI_ATTR void VKAPI_CALL CmdDrawIndexed(VkCommandBuffer cb, uint32_t n, uint32_t i, uint32_t fi, int32_t vo,
                                          uint32_t fin) {
    DeviceData* d = FindDevice(cb);
    d->CmdDrawIndexed(cb, n, i, fi, vo, fin);
    if (DrawMarks()) {
        VkBuffer ib;
        VkDeviceSize io;
        int it;
        {
            std::lock_guard l(d->mtx);
            auto& st = d->cbs[cb];
            ib = st.indexBuffer, io = st.indexOffset, it = st.indexType;
        }
        char what[160];
        std::snprintf(what, sizeof(what), "indexed draw (first %u, vertex offset %d, index buffer %p +%llu type %d)", fi, vo,
                      (void*)ib, (unsigned long long)io, it);
        DrawMark(d, cb, what, n, i);
    }
}
VKAPI_ATTR void VKAPI_CALL CmdDrawIndirect(VkCommandBuffer cb, VkBuffer b, VkDeviceSize o, uint32_t n, uint32_t s) {
    DeviceData* d = FindDevice(cb);
    d->CmdDrawIndirect(cb, b, o, n, s);
    DrawMark(d, cb, "indirect draw", n, s);
}
VKAPI_ATTR void VKAPI_CALL CmdDrawIndexedIndirect(VkCommandBuffer cb, VkBuffer b, VkDeviceSize o, uint32_t n,
                                                  uint32_t s) {
    DeviceData* d = FindDevice(cb);
    d->CmdDrawIndexedIndirect(cb, b, o, n, s);
    DrawMark(d, cb, "indexed indirect draw", n, s);
}
VKAPI_ATTR void VKAPI_CALL CmdDrawIndirectCount(VkCommandBuffer cb, VkBuffer b, VkDeviceSize o, VkBuffer cbuf,
                                                VkDeviceSize co, uint32_t n, uint32_t s) {
    DeviceData* d = FindDevice(cb);
    (d->CmdDrawIndirectCount ? d->CmdDrawIndirectCount : d->CmdDrawIndirectCountKHR)(cb, b, o, cbuf, co, n, s);
    DrawMark(d, cb, "indirect count draw", n, s);
}
VKAPI_ATTR void VKAPI_CALL CmdDrawIndexedIndirectCount(VkCommandBuffer cb, VkBuffer b, VkDeviceSize o, VkBuffer cbuf,
                                                       VkDeviceSize co, uint32_t n, uint32_t s) {
    DeviceData* d = FindDevice(cb);
    (d->CmdDrawIndexedIndirectCount ? d->CmdDrawIndexedIndirectCount : d->CmdDrawIndexedIndirectCountKHR)(
        cb, b, o, cbuf, co, n, s);
    DrawMark(d, cb, "indexed indirect count draw", n, s);
}

// ---- pass dump (diagnosis) ----
// BONFIRE_MALI_DUMP_DIR=<dir> BONFIRE_MALI_DUMP_TRIGGER=<file>: creating the trigger file makes the command
// buffers begun next copy the colour attachments of their next BONFIRE_MALI_DUMP_PASSES (48) dynamic rendering
// passes, at vkCmdEndRendering, into <dir>/dNNNN_pPPP_aA_WxH_fFMT.raw (tightly packed texels of mip/layer of the
// view). The queue waits after the submit that carries them. Off (no tracking at all) without the variables.
const char* DumpDir() {
    static const char* dir = [] {
        const char* e = std::getenv("BONFIRE_MALI_DUMP_DIR");
        return e && *e ? e : nullptr;
    }();
    return dir;
}

uint32_t TexelBytes(VkFormat f) {
    const uint32_t v = static_cast<uint32_t>(f);
    if (v >= 9 && v <= 15) return 1;
    if (v >= 16 && v <= 22) return 2;
    if (v >= 37 && v <= 69) return 4;
    if (v >= 70 && v <= 76) return 2;
    if (v >= 77 && v <= 83) return 4;
    if (v >= 91 && v <= 97) return 8;
    if (v >= 98 && v <= 100) return 4;
    if (v >= 101 && v <= 103) return 8;
    if (v >= 107 && v <= 109) return 16;
    if (v == 122 || v == 123) return 4;
    return 0;
}

void DumpBeginLocked(DeviceData* d, CbState& st) {
    st.dumping = false;
    st.passViews.clear();
    for (auto& j : st.jobs) {
        d->DestroyBuffer(d->device, j.buf, nullptr);
        d->FreeMemory(d->device, j.mem, nullptr);
    }
    st.jobs.clear();
    if (!DumpDir()) return;
    static const char* trigger = std::getenv("BONFIRE_MALI_DUMP_TRIGGER");
    if (trigger && std::remove(trigger) == 0) {
        const char* n = std::getenv("BONFIRE_MALI_DUMP_PASSES");
        d->dumpLeft = n ? std::max(1, std::atoi(n)) : 48;
        Log("dump: armed for %d passes into %s", d->dumpLeft, DumpDir());
    }
    st.dumping = d->dumpLeft > 0;
}

void BeginRenderingCommon(PFN_vkCmdBeginRendering next, VkCommandBuffer cb, const VkRenderingInfo* ri) {
    DeviceData* d = FindDevice(cb);
    if ((Marks() || GpuTime()) && !(ri->flags & VK_RENDERING_RESUMING_BIT))
        Mark(d, cb, "before pass %ux%u, %u colours (view0 %p), depth view %p", ri->renderArea.extent.width,
             ri->renderArea.extent.height, ri->colorAttachmentCount,
             ri->colorAttachmentCount ? (void*)ri->pColorAttachments[0].imageView : nullptr,
             ri->pDepthAttachment ? (void*)ri->pDepthAttachment->imageView : nullptr);
    if (Marks() || GpuTime()) {
        std::lock_guard l(d->mtx);
        d->cbs[cb].markSuspends = (ri->flags & VK_RENDERING_SUSPENDING_BIT) != 0;
    }
    struct PassBegun {
        DeviceData* d;
        VkCommandBuffer cb;
        const VkRenderingInfo* ri;
        ~PassBegun() { DrawMarksPassBegin(d, cb, ri); }
    } begun{d, cb, ri};
    if (DumpDir()) {
        std::lock_guard l(d->mtx);
        CbState& st = d->cbs[cb];
        st.passViews.clear();
        st.passSampled.clear();
        st.passSuspends = (ri->flags & VK_RENDERING_SUSPENDING_BIT) != 0;
        if (st.dumping && d->dumpLeft > 0) {
            Log("dump: pass %u begins: %u colours, area %ux%u, flags 0x%x, load0 %d view0 %p, depth %p", d->dumpPass,
                ri->colorAttachmentCount, ri->renderArea.extent.width, ri->renderArea.extent.height, ri->flags,
                ri->colorAttachmentCount ? (int)ri->pColorAttachments[0].loadOp : -1,
                ri->colorAttachmentCount ? (void*)ri->pColorAttachments[0].imageView : nullptr,
                ri->pDepthAttachment ? (void*)ri->pDepthAttachment->imageView : nullptr);
        }
        if (st.dumping)
            for (uint32_t i = 0; i < ri->colorAttachmentCount && i < 4; ++i)
                if (ri->pColorAttachments[i].imageView)
                    st.passViews.emplace_back(ri->pColorAttachments[i].imageView, ri->pColorAttachments[i].imageLayout);
    }
    next(cb, ri);
}
VKAPI_ATTR void VKAPI_CALL CmdBeginRendering(VkCommandBuffer cb, const VkRenderingInfo* ri) {
    BeginRenderingCommon(FindDevice(cb)->CmdBeginRendering, cb, ri);
}
VKAPI_ATTR void VKAPI_CALL CmdBeginRenderingKHR(VkCommandBuffer cb, const VkRenderingInfo* ri) {
    BeginRenderingCommon(FindDevice(cb)->CmdBeginRenderingKHR, cb, ri);
}

void EndRenderingCommon(PFN_vkCmdEndRendering next, VkCommandBuffer cb) {
    DeviceData* d = FindDevice(cb);
    DrawMarksPassEnd(d, cb);
    next(cb);
    if (Marks() || GpuTime()) {
        bool suspends;
        {
            std::lock_guard l(d->mtx);
            suspends = d->cbs[cb].markSuspends;
        }
        if (!suspends) Mark(d, cb, "after pass");
    }
    if (!DumpDir()) return;
    std::lock_guard l(d->mtx);
    CbState& st = d->cbs[cb];
    if (!st.dumping || st.passViews.empty() || st.passSuspends) return;
    if (d->dumpLeft <= 0) {
        st.dumping = false;
        return;
    }
    const uint32_t pass = d->dumpPass++;
    --d->dumpLeft;
    std::vector<std::pair<VkImageView, VkImageLayout>> all = st.passViews;
    const size_t nColor = all.size();
    all.insert(all.end(), st.passSampled.begin(), st.passSampled.end());
    for (size_t idx = 0; idx < all.size(); ++idx) {
        const auto [view, layout] = all[idx];
        const bool sampledImg = idx >= nColor;
        const uint32_t a = sampledImg ? 8 + uint32_t(idx - nColor) : uint32_t(idx);
        auto vi = d->viewRecs.find(view);
        if (vi == d->viewRecs.end()) continue;
        auto ii = d->imgRecs.find(vi->second.image);
        if (ii == d->imgRecs.end()) continue;
        const ImgRec& img = ii->second;
        const uint32_t bpp = TexelBytes(vi->second.format);
        if (!bpp || !(img.usage & VK_IMAGE_USAGE_TRANSFER_SRC_BIT)) {
            Log("dump: pass %u attachment %u skipped (format %u, usage 0x%x)", pass, a, vi->second.format, img.usage);
            continue;
        }
        const uint32_t w = std::max(1u, img.extent.width >> vi->second.mip);
        const uint32_t h = std::max(1u, img.extent.height >> vi->second.mip);
        DumpJob j{VK_NULL_HANDLE, VK_NULL_HANDLE, w, h, vi->second.format, pass, a};
        VkBufferCreateInfo bci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, nullptr, 0, VkDeviceSize(w) * h * bpp,
                               VK_BUFFER_USAGE_TRANSFER_DST_BIT, VK_SHARING_MODE_EXCLUSIVE};
        if (d->CreateBuffer(d->device, &bci, nullptr, &j.buf) != VK_SUCCESS) continue;
        VkMemoryRequirements req;
        d->GetBufferMemoryRequirements(d->device, j.buf, &req);
        VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, req.size,
                                 PickMemoryType(d, d->physical, req.memoryTypeBits,
                                                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)};
        if (d->AllocateMemory(d->device, &mai, nullptr, &j.mem) != VK_SUCCESS ||
            d->BindBufferMemory(d->device, j.buf, j.mem, 0) != VK_SUCCESS) {
            d->DestroyBuffer(d->device, j.buf, nullptr);
            if (j.mem) d->FreeMemory(d->device, j.mem, nullptr);
            continue;
        }
        const VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, vi->second.mip, 1, vi->second.layer, 1};
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, nullptr,
                               VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_SHADER_READ_BIT,
                               VK_ACCESS_TRANSFER_READ_BIT, layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                               VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED, vi->second.image, range};
        d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0,
                              nullptr, 0, nullptr, 1, &b);
        VkBufferImageCopy c{0, 0, 0, {VK_IMAGE_ASPECT_COLOR_BIT, vi->second.mip, vi->second.layer, 1}, {0, 0, 0},
                            {w, h, 1}};
        d->CmdCopyImageToBuffer(cb, vi->second.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, j.buf, 1, &c);
        b.srcAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
        b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
        b.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
        b.newLayout = layout;
        d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0,
                              nullptr, 1, &b);
        st.jobs.push_back(j);
    }
    st.passViews.clear();
    st.passSampled.clear();
}
VKAPI_ATTR void VKAPI_CALL CmdEndRendering(VkCommandBuffer cb) { EndRenderingCommon(FindDevice(cb)->CmdEndRendering, cb); }
VKAPI_ATTR void VKAPI_CALL CmdEndRenderingKHR(VkCommandBuffer cb) {
    EndRenderingCommon(FindDevice(cb)->CmdEndRenderingKHR, cb);
}

// After a submit carrying dumps: wait, write the files, free.
void DumpAfterSubmit(DeviceData* d, VkQueue queue, const std::vector<VkCommandBuffer>& cbs) {
    std::vector<DumpJob> jobs;
    {
        std::lock_guard l(d->mtx);
        for (VkCommandBuffer cb : cbs) {
            auto it = d->cbs.find(cb);
            if (it == d->cbs.end() || it->second.jobs.empty()) continue;
            for (auto& j : it->second.jobs) jobs.push_back(j);
            it->second.jobs.clear();
        }
    }
    if (jobs.empty()) return;
    d->QueueWaitIdle(queue);
    const uint32_t seq = d->dumpSeq++;
    for (auto& j : jobs) {
        void* p = nullptr;
        const size_t size = size_t(j.w) * j.h * TexelBytes(j.fmt);
        if (d->MapMemory(d->device, j.mem, 0, VK_WHOLE_SIZE, 0, &p) == VK_SUCCESS) {
            char path[512];
            std::snprintf(path, sizeof(path), "%s/d%04u_p%03u_a%u_%ux%u_f%u.raw", DumpDir(), seq, j.pass, j.att, j.w,
                          j.h, static_cast<uint32_t>(j.fmt));
            if (FILE* f = std::fopen(path, "wb")) {
                std::fwrite(p, 1, size, f);
                std::fclose(f);
            }
            d->UnmapMemory(d->device, j.mem);
        }
        d->DestroyBuffer(d->device, j.buf, nullptr);
        d->FreeMemory(d->device, j.mem, nullptr);
    }
    Log("dump: %zu attachments written (submit %u)", jobs.size(), seq);
}

VKAPI_ATTR VkResult VKAPI_CALL QueueSubmit(VkQueue queue, uint32_t n, const VkSubmitInfo* si, VkFence fence) {
    DeviceData* d = FindDevice(queue);
    const VkResult r = d->QueueSubmit(queue, n, si, fence);
    if (r == VK_ERROR_DEVICE_LOST) MarksReportLost(d);

    if ((DumpDir() || GpuTime()) && r == VK_SUCCESS) {
        std::vector<VkCommandBuffer> cbs;
        for (uint32_t i = 0; i < n; ++i)
            for (uint32_t k = 0; k < si[i].commandBufferCount; ++k) cbs.push_back(si[i].pCommandBuffers[k]);
        if (DumpDir()) DumpAfterSubmit(d, queue, cbs);
        TimeAfterSubmit(d, queue, cbs);
    }
    return r;
}
VkResult QueueSubmit2Common(PFN_vkQueueSubmit2 next, VkQueue queue, uint32_t n, const VkSubmitInfo2* si,
                            VkFence fence) {
    DeviceData* d = FindDevice(queue);
    const VkResult r = next(queue, n, si, fence);
    if (r == VK_ERROR_DEVICE_LOST) MarksReportLost(d);

    if ((DumpDir() || GpuTime()) && r == VK_SUCCESS) {
        std::vector<VkCommandBuffer> cbs;
        for (uint32_t i = 0; i < n; ++i)
            for (uint32_t k = 0; k < si[i].commandBufferInfoCount; ++k)
                cbs.push_back(si[i].pCommandBufferInfos[k].commandBuffer);
        if (DumpDir()) DumpAfterSubmit(d, queue, cbs);
        TimeAfterSubmit(d, queue, cbs);
    }
    return r;
}
VKAPI_ATTR VkResult VKAPI_CALL QueueSubmit2(VkQueue queue, uint32_t n, const VkSubmitInfo2* si, VkFence fence) {
    return QueueSubmit2Common(FindDevice(queue)->QueueSubmit2, queue, n, si, fence);
}
VKAPI_ATTR VkResult VKAPI_CALL QueueSubmit2KHR(VkQueue queue, uint32_t n, const VkSubmitInfo2* si, VkFence fence) {
    return QueueSubmit2Common(FindDevice(queue)->QueueSubmit2KHR, queue, n, si, fence);
}

VKAPI_ATTR VkResult VKAPI_CALL BeginCommandBuffer(VkCommandBuffer cb, const VkCommandBufferBeginInfo* bi) {
    DeviceData* d = FindDevice(cb);
    {
        std::lock_guard l(d->mtx);
        auto it = d->cbs.find(cb);
        if (it != d->cbs.end()) RecycleLocked(d, it->second);
        if (DumpDir()) DumpBeginLocked(d, d->cbs[cb]);
    }
    const VkResult r = d->BeginCommandBuffer(cb, bi);
    if (r == VK_SUCCESS && !(bi->flags & VK_COMMAND_BUFFER_USAGE_RENDER_PASS_CONTINUE_BIT)) TimeBegin(d, cb);
    return r;
}

VKAPI_ATTR VkResult VKAPI_CALL EndCommandBuffer(VkCommandBuffer cb) {
    DeviceData* d = FindDevice(cb);
    TimeEnd(d, cb);
    return d->EndCommandBuffer(cb);
}

VKAPI_ATTR VkResult VKAPI_CALL ResetCommandBuffer(VkCommandBuffer cb, VkCommandBufferResetFlags f) {
    DeviceData* d = FindDevice(cb);
    {
        std::lock_guard l(d->mtx);
        auto it = d->cbs.find(cb);
        if (it != d->cbs.end()) RecycleLocked(d, it->second);
    }
    return d->ResetCommandBuffer(cb, f);
}

VKAPI_ATTR VkResult VKAPI_CALL ResetCommandPool(VkDevice device, VkCommandPool pool, VkCommandPoolResetFlags f) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        for (auto& [cb, st] : d->cbs)
            if (st.cmdPool == pool) RecycleLocked(d, st);
    }
    return d->ResetCommandPool(device, pool, f);
}

VKAPI_ATTR void VKAPI_CALL DestroyCommandPool(VkDevice device, VkCommandPool pool, const VkAllocationCallbacks* a) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        for (auto it = d->cbs.begin(); it != d->cbs.end();) {
            if (it->second.cmdPool == pool) {
                RecycleLocked(d, it->second);
                it = d->cbs.erase(it);
            } else {
                ++it;
            }
        }
    }
    d->DestroyCommandPool(device, pool, a);
}

VKAPI_ATTR void VKAPI_CALL DestroyDevice(VkDevice device, const VkAllocationCallbacks* alloc) {
    if (!device) return;
    void* k = Key(device);
    std::unique_ptr<DeviceData> owned;
    {
        std::unique_lock l(g_lock);
        auto it = g_devices.find(k);
        if (it == g_devices.end()) return;
        owned = std::move(it->second);
        g_devices.erase(it);
        if (g_lastKey == k) g_lastKey = nullptr, g_lastDevice = nullptr;
    }
    DeviceData* d = owned.get();
    Log("device destroyed: pushes %llu (+%llu template), null descriptors patched %llu, null vertex buffers %llu, "
        "unwritten push bindings filled %llu, divisor != 1 bindings %llu, descriptor pools %u",
        (unsigned long long)d->pushes.load(), (unsigned long long)d->templatePushes.load(),
        (unsigned long long)d->nullPatched.load(), (unsigned long long)d->nullVertex.load(),
        (unsigned long long)d->unwrittenFilled.load(), (unsigned long long)d->divisorOther.load(), d->poolsCreated);
    for (auto& [cb, st] : d->cbs) RecycleLocked(d, st);
    for (VkDescriptorPool p : d->freePools) d->DestroyDescriptorPool(device, p, nullptr);
    for (const ParamChunk& c : d->freeParams) {
        d->DestroyBuffer(device, c.buffer, nullptr);
        d->FreeMemory(device, c.memory, nullptr);
    }
    for (auto& [img, bi] : d->bcImages)
        for (VkImageView v : bi.storageViews)
            if (v) d->DestroyImageView(device, v, nullptr);
    for (VkPipeline p : d->decodePipes)
        if (p) d->DestroyPipeline(device, p, nullptr);
    for (VkShaderModule m : d->decodeModules)
        if (m) d->DestroyShaderModule(device, m, nullptr);
    if (d->decodePl) d->DestroyPipelineLayout(device, d->decodePl, nullptr);
    if (d->decodeDsl) d->DestroyDescriptorSetLayout(device, d->decodeDsl, nullptr);
    Log("BC emulation: %llu BC images, %llu uploads (%llu regions) decoded, %llu copies skipped, %llu non-BC views",
        (unsigned long long)d->bcCreated.load(), (unsigned long long)d->bcUploads.load(),
        (unsigned long long)d->bcRegions.load(), (unsigned long long)d->bcSkipped.load(),
        (unsigned long long)d->bcOtherViews.load());
    DestroyDummies(d);
    d->DestroyDevice(device, alloc);
}

// ---------------------------------------------------------------------------------------------------------------
// Instance-level entry points.

void AppendEmulated(std::vector<VkExtensionProperties>& exts) {
    for (const auto& e : kEmulatedExtensions) {
        bool have = false;
        for (const auto& x : exts) have |= std::strcmp(x.extensionName, e.extensionName) == 0;
        if (!have) exts.push_back(e);
    }
}

VkResult CopyOut(const std::vector<VkExtensionProperties>& v, uint32_t* count, VkExtensionProperties* out) {
    if (!out) {
        *count = static_cast<uint32_t>(v.size());
        return VK_SUCCESS;
    }
    const uint32_t n = std::min<uint32_t>(*count, static_cast<uint32_t>(v.size()));
    std::copy(v.begin(), v.begin() + n, out);
    *count = n;
    return n < v.size() ? VK_INCOMPLETE : VK_SUCCESS;
}

VKAPI_ATTR VkResult VKAPI_CALL EnumerateDeviceExtensionProperties(VkPhysicalDevice pd, const char* layerName,
                                                                  uint32_t* count, VkExtensionProperties* out) {
    InstanceData* inst = FindPhys(pd);
    const bool arm = IsArm(inst, pd);
    if (layerName && std::strcmp(layerName, kLayerName) == 0) {
        std::vector<VkExtensionProperties> v;
        if (arm || !inst) AppendEmulated(v);
        return CopyOut(v, count, out);
    }
    if (!inst) return VK_ERROR_INITIALIZATION_FAILED;
    if (!arm || layerName) return inst->EnumerateDeviceExtensionProperties(pd, layerName, count, out);
    uint32_t n = 0;
    VkResult r = inst->EnumerateDeviceExtensionProperties(pd, nullptr, &n, nullptr);
    if (r != VK_SUCCESS) return r;
    std::vector<VkExtensionProperties> v(n);
    r = inst->EnumerateDeviceExtensionProperties(pd, nullptr, &n, v.data());
    if (r < 0) return r;
    v.resize(n);
    AppendEmulated(v);
    return CopyOut(v, count, out);
}

VKAPI_ATTR void VKAPI_CALL GetPhysicalDeviceFeatures2(VkPhysicalDevice pd, VkPhysicalDeviceFeatures2* f) {
    InstanceData* inst = FindPhys(pd);
    if (!IsArm(inst, pd)) return inst->GetFeatures2(pd, f);
    {
        Unlinker un;
        static const uint32_t kStrip[] = {kStRobust2Features, kStDivisorFeatures};
        un.Strip(f, kStrip);
        inst->GetFeatures2(pd, f);
    }
    f->features.textureCompressionBC = VK_TRUE; // decoded in compute (BC emulation)
    for (auto* s = reinterpret_cast<VkBaseOutStructure*>(f->pNext); s; s = s->pNext) {
        if (static_cast<uint32_t>(s->sType) == kStRobust2Features) {
            auto* r2 = reinterpret_cast<VkPhysicalDeviceRobustness2FeaturesEXT*>(s);
            r2->robustBufferAccess2 = VK_FALSE;
            r2->robustImageAccess2 = VK_FALSE;
            r2->nullDescriptor = VK_TRUE;
        } else if (static_cast<uint32_t>(s->sType) == kStDivisorFeatures) {
            auto* dv = reinterpret_cast<VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT*>(s);
            dv->vertexAttributeInstanceRateDivisor = VK_TRUE;
            dv->vertexAttributeInstanceRateZeroDivisor = VK_FALSE;
        }
    }
}

VKAPI_ATTR void VKAPI_CALL GetPhysicalDeviceProperties2(VkPhysicalDevice pd, VkPhysicalDeviceProperties2* p) {
    InstanceData* inst = FindPhys(pd);
    if (!IsArm(inst, pd)) return inst->GetProperties2(pd, p);
    {
        Unlinker un;
        static const uint32_t kStrip[] = {kStPushDescProps, kStDivisorPropsExt, kStDivisorPropsKhr, kStRobust2Props};
        un.Strip(p, kStrip);
        inst->GetProperties2(pd, p);
    }
    for (auto* s = reinterpret_cast<VkBaseOutStructure*>(p->pNext); s; s = s->pNext) {
        switch (static_cast<uint32_t>(s->sType)) {
        case kStPushDescProps:
            reinterpret_cast<VkPhysicalDevicePushDescriptorPropertiesKHR*>(s)->maxPushDescriptors = kMaxPushDescriptors;
            break;
        case kStDivisorPropsExt:
            reinterpret_cast<VkPhysicalDeviceVertexAttributeDivisorPropertiesEXT*>(s)->maxVertexAttribDivisor = 0xffffffffu;
            break;
        case kStDivisorPropsKhr: {
            struct Props {
                VkStructureType sType;
                void* pNext;
                uint32_t maxVertexAttribDivisor;
                VkBool32 supportsNonZeroFirstInstance;
            };
            auto* pr = reinterpret_cast<Props*>(s);
            pr->maxVertexAttribDivisor = 0xffffffffu;
            pr->supportsNonZeroFirstInstance = VK_FALSE;
            break;
        }
        case kStRobust2Props: {
            auto* r2 = reinterpret_cast<VkPhysicalDeviceRobustness2PropertiesEXT*>(s);
            r2->robustStorageBufferAccessSizeAlignment = 4;
            r2->robustUniformBufferAccessSizeAlignment = 256;
            break;
        }
        default: break;
        }
    }
}


VKAPI_ATTR void VKAPI_CALL GetPhysicalDeviceFeatures(VkPhysicalDevice pd, VkPhysicalDeviceFeatures* f) {
    InstanceData* inst = FindPhys(pd);
    inst->GetFeatures(pd, f);
    if (IsArm(inst, pd)) f->textureCompressionBC = VK_TRUE;
}

void MaskBcFormatProperties(VkFormatProperties& p) {
    p.linearTilingFeatures &= kBcFeatureMask;
    p.optimalTilingFeatures &= kBcFeatureMask;
    p.bufferFeatures = 0;
}

VKAPI_ATTR void VKAPI_CALL GetPhysicalDeviceFormatProperties(VkPhysicalDevice pd, VkFormat f, VkFormatProperties* p) {
    InstanceData* inst = FindPhys(pd);
    if (!IsBcFormat(f) || !IsArm(inst, pd)) return inst->GetFormatProperties(pd, f, p);
    inst->GetFormatProperties(pd, Substitute(f), p);
    MaskBcFormatProperties(*p);
}

VKAPI_ATTR void VKAPI_CALL GetPhysicalDeviceFormatProperties2(VkPhysicalDevice pd, VkFormat f, VkFormatProperties2* p) {
    InstanceData* inst = FindPhys(pd);
    if (!IsBcFormat(f) || !IsArm(inst, pd)) return inst->GetFormatProperties2(pd, f, p);
    inst->GetFormatProperties2(pd, Substitute(f), p);
    MaskBcFormatProperties(p->formatProperties);
    if (auto* p3 = FindInChain<VkFormatProperties3>(p->pNext, VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_3)) {
        p3->linearTilingFeatures &= VkFormatFeatureFlags2(kBcFeatureMask);
        p3->optimalTilingFeatures &= VkFormatFeatureFlags2(kBcFeatureMask);
        p3->bufferFeatures = 0;
    }
}

VKAPI_ATTR VkResult VKAPI_CALL GetPhysicalDeviceImageFormatProperties(VkPhysicalDevice pd, VkFormat f, VkImageType type,
                                                                      VkImageTiling tiling, VkImageUsageFlags usage,
                                                                      VkImageCreateFlags flags, VkImageFormatProperties* out) {
    InstanceData* inst = FindPhys(pd);
    if (!IsBcFormat(f) || !IsArm(inst, pd)) return inst->GetImageFormatProperties(pd, f, type, tiling, usage, flags, out);
    if (flags & VK_IMAGE_CREATE_BLOCK_TEXEL_VIEW_COMPATIBLE_BIT) return VK_ERROR_FORMAT_NOT_SUPPORTED; // no block views
    return inst->GetImageFormatProperties(pd, Substitute(f), type, tiling, usage | VK_IMAGE_USAGE_STORAGE_BIT,
                                          flags | VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT | VK_IMAGE_CREATE_EXTENDED_USAGE_BIT, out);
}

VKAPI_ATTR VkResult VKAPI_CALL GetPhysicalDeviceImageFormatProperties2(VkPhysicalDevice pd,
                                                                       const VkPhysicalDeviceImageFormatInfo2* info,
                                                                       VkImageFormatProperties2* out) {
    InstanceData* inst = FindPhys(pd);
    if (!IsBcFormat(info->format) || !IsArm(inst, pd)) return inst->GetImageFormatProperties2(pd, info, out);
    if (info->flags & VK_IMAGE_CREATE_BLOCK_TEXEL_VIEW_COMPATIBLE_BIT) return VK_ERROR_FORMAT_NOT_SUPPORTED;
    VkPhysicalDeviceImageFormatInfo2 copy = *info;
    copy.format = Substitute(info->format);
    copy.usage |= VK_IMAGE_USAGE_STORAGE_BIT;
    copy.flags |= VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT | VK_IMAGE_CREATE_EXTENDED_USAGE_BIT;
    Unlinker un;
    static const uint32_t kStrip[] = {VK_STRUCTURE_TYPE_IMAGE_FORMAT_LIST_CREATE_INFO};
    un.Strip(&copy, kStrip);
    return inst->GetImageFormatProperties2(pd, &copy, out);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateDevice(VkPhysicalDevice pd, const VkDeviceCreateInfo* ci,
                                            const VkAllocationCallbacks* alloc, VkDevice* out) {
    InstanceData* inst = FindPhys(pd);
    if (!inst) return VK_ERROR_INITIALIZATION_FAILED;
    // Layer mode: take our link and advance the chain for the next layer.
    PFN_vkGetInstanceProcAddr gipa = inst->nextGipa;
    PFN_vkGetDeviceProcAddr gdpa = nullptr;
    PFN_SetDeviceLoaderData setData = nullptr;
    DeviceChainInfo* link = nullptr;
    for (auto* s = static_cast<const VkBaseInStructure*>(ci->pNext); s; s = s->pNext) {
        if (static_cast<uint32_t>(s->sType) != kStLoaderDeviceInfo) continue;
        auto* info = reinterpret_cast<DeviceChainInfo*>(const_cast<VkBaseInStructure*>(s));
        if (info->function == 0 && !link) link = info;
        if (info->function == 1) setData = info->u.pfnSetDeviceLoaderData;
    }
    PFN_vkCreateDevice nextCreate = inst->CreateDevice;
    DeviceLink vLink{};
    DeviceChainInfo vChain{}, vData{};
    VkDeviceCreateInfo vci;
    if (!link && inst->vvl) {
        PFN_vkGetInstanceProcAddr sys = SystemLoaderGipa();
        vLink = {nullptr, sys, reinterpret_cast<PFN_vkGetDeviceProcAddr>(sys(inst->instance, "vkGetDeviceProcAddr"))};
        vChain.sType = static_cast<VkStructureType>(kStLoaderDeviceInfo);
        vChain.pNext = ci->pNext;
        vChain.function = 0;
        vChain.u.pLayerInfo = &vLink;
        vData.sType = static_cast<VkStructureType>(kStLoaderDeviceInfo);
        vData.pNext = &vChain;
        vData.function = 1;
        vData.u.pfnSetDeviceLoaderData = reinterpret_cast<PFN_SetDeviceLoaderData>(NoopSetLoaderData);
        vci = *ci;
        vci.pNext = &vData;
        ci = &vci;
    }
    if (link) {
        gipa = link->u.pLayerInfo->pfnNextGetInstanceProcAddr;
        gdpa = link->u.pLayerInfo->pfnNextGetDeviceProcAddr;
        nextCreate = reinterpret_cast<PFN_vkCreateDevice>(gipa(inst->instance, "vkCreateDevice"));
        link->u.pLayerInfo = link->u.pLayerInfo->pNext;
    } else {
        gdpa = reinterpret_cast<PFN_vkGetDeviceProcAddr>(gipa(inst->instance, "vkGetDeviceProcAddr"));
    }
    const bool arm = IsArm(inst, pd);
    VkResult r;
    if (!arm) {
        r = nextCreate(pd, ci, alloc, out);
    } else {
        VkDeviceCreateInfo copy = *ci;
        std::vector<const char*> names;
        for (uint32_t i = 0; i < ci->enabledExtensionCount; ++i) {
            const char* e = ci->ppEnabledExtensionNames[i];
            bool emulated = false;
            for (const auto& x : kEmulatedExtensions) emulated |= std::strcmp(e, x.extensionName) == 0;
            if (emulated) Log("vkCreateDevice: %s emulated, not passed to the driver", e);
            else names.push_back(e);
        }
        copy.enabledExtensionCount = static_cast<uint32_t>(names.size());
        copy.ppEnabledExtensionNames = names.data();
        if (auto* r2 = FindInChain<VkPhysicalDeviceRobustness2FeaturesEXT>(ci->pNext, kStRobust2Features))
            Log("vkCreateDevice: robustness2 asked robustBufferAccess2=%u robustImageAccess2=%u nullDescriptor=%u",
                r2->robustBufferAccess2, r2->robustImageAccess2, r2->nullDescriptor);
        Unlinker un;
        static const uint32_t kStrip[] = {kStRobust2Features, kStDivisorFeatures};
        un.Strip(&copy, kStrip);
        // textureCompressionBC is emulated: never asked of the driver.
        VkPhysicalDeviceFeatures features1;
        if (copy.pEnabledFeatures) {
            features1 = *copy.pEnabledFeatures;
            features1.textureCompressionBC = VK_FALSE;
            copy.pEnabledFeatures = &features1;
        }
        auto* f2 = FindInChain<VkPhysicalDeviceFeatures2>(ci->pNext, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2);
        const VkBool32 bcAsked = f2 ? f2->features.textureCompressionBC : VK_FALSE;
        if (f2) f2->features.textureCompressionBC = VK_FALSE;
        VkPhysicalDeviceFeatures have{};
        inst->GetFeatures(pd, &have);
        {
            const VkPhysicalDeviceFeatures* want = f2 ? &f2->features : copy.pEnabledFeatures;
            if (want)
                Log("features (asked/driver): clipDistance %u/%u cullDistance %u/%u tessellation %u/%u geometry %u/%u "
                    "depthClamp %u/%u dualSrcBlend %u/%u logicOp %u/%u multiViewport %u/%u",
                    want->shaderClipDistance, have.shaderClipDistance, want->shaderCullDistance, have.shaderCullDistance,
                    want->tessellationShader, have.tessellationShader, want->geometryShader, have.geometryShader,
                    want->depthClamp, have.depthClamp, want->dualSrcBlend, have.dualSrcBlend, want->logicOp,
                    have.logicOp, want->multiViewport, have.multiViewport);
        }
        // BONFIRE_MALI_ROBUST=1: robustBufferAccess forced on, =0 forced off (tests).
        const char* robustEnv = std::getenv("BONFIRE_MALI_ROBUST");
        const bool forceRobust = robustEnv && *robustEnv == '1';
        if (robustEnv && *robustEnv == '0') {
            if (f2) f2->features.robustBufferAccess = VK_FALSE;
            else if (copy.pEnabledFeatures) features1.robustBufferAccess = VK_FALSE;
            Log("features: robustBufferAccess forced off (BONFIRE_MALI_ROBUST=0)");
        }
        const VkBool32 robustAsked = f2 ? f2->features.robustBufferAccess
                                        : (copy.pEnabledFeatures ? copy.pEnabledFeatures->robustBufferAccess : VK_FALSE);
        Log("features: robustBufferAccess asked %u%s", robustAsked, forceRobust ? ", forced on (BONFIRE_MALI_ROBUST=1)" : "");
        if (forceRobust) {
            if (f2) f2->features.robustBufferAccess = VK_TRUE;
            else if (copy.pEnabledFeatures) features1.robustBufferAccess = VK_TRUE;
        }
        r = nextCreate(pd, &copy, alloc, out);
        if (f2) f2->features.textureCompressionBC = bcAsked;
        if (f2) f2->features.robustBufferAccess = robustAsked;
        Log("vkCreateDevice on the Arm driver: %d", static_cast<int>(r));
    }
    if (r != VK_SUCCESS) return r;

    auto d = std::make_unique<DeviceData>();
    d->device = *out;
    d->inst = inst;
    d->active = arm;
    d->nextGdpa = gdpa;
    d->setLoaderData = link ? setData : nullptr;
    if (arm) {
#define BM_LOAD(name) d->name = reinterpret_cast<PFN_vk##name>(gdpa(*out, "vk" #name));
        BM_DEVICE_FUNCS(BM_LOAD)
#undef BM_LOAD
        d->CmdBindVertexBuffers2EXT = reinterpret_cast<PFN_vkCmdBindVertexBuffers2>(gdpa(*out, "vkCmdBindVertexBuffers2EXT"));
        d->CreateDescriptorUpdateTemplateKHR =
            reinterpret_cast<PFN_vkCreateDescriptorUpdateTemplate>(gdpa(*out, "vkCreateDescriptorUpdateTemplateKHR"));
        d->CmdCopyBufferToImage2 = reinterpret_cast<PFN_vkCmdCopyBufferToImage2>(gdpa(*out, "vkCmdCopyBufferToImage2"));
        d->CmdCopyBufferToImage2KHR =
            reinterpret_cast<PFN_vkCmdCopyBufferToImage2>(gdpa(*out, "vkCmdCopyBufferToImage2KHR"));
        d->physical = pd;
        {
            VkPhysicalDeviceFeatures have{};
            inst->GetFeatures(pd, &have);
            d->clipDistanceOk = have.shaderClipDistance, d->cullDistanceOk = have.shaderCullDistance;
        }
        {
            VkPhysicalDeviceProperties2 pp{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
            inst->GetProperties2(pd, &pp);
            d->maxSsboRange = pp.properties.limits.maxStorageBufferRange;
            d->maxTexelElements = pp.properties.limits.maxTexelBufferElements;
            d->tsPeriodNs = pp.properties.limits.timestampPeriod;
            Log("limits: maxStorageBufferRange %u, maxUniformBufferRange %u, maxTexelBufferElements %u",
                pp.properties.limits.maxStorageBufferRange, pp.properties.limits.maxUniformBufferRange,
                pp.properties.limits.maxTexelBufferElements);
        }
        if (Marks()) MarksInit(d.get());
#define BM_LOAD2(member, name) d->member = reinterpret_cast<decltype(d->member)>(gdpa(*out, name));
        BM_LOAD2(CmdBeginRendering, "vkCmdBeginRendering")
        BM_LOAD2(CmdBeginRenderingKHR, "vkCmdBeginRenderingKHR")
        BM_LOAD2(CmdEndRendering, "vkCmdEndRendering")
        BM_LOAD2(CmdEndRenderingKHR, "vkCmdEndRenderingKHR")
        BM_LOAD2(QueueSubmit2, "vkQueueSubmit2")
        BM_LOAD2(QueueSubmit2KHR, "vkQueueSubmit2KHR")
        BM_LOAD2(CmdCopyBuffer2, "vkCmdCopyBuffer2")
        BM_LOAD2(CmdDrawIndirectCount, "vkCmdDrawIndirectCount")
        BM_LOAD2(CmdDrawIndirectCountKHR, "vkCmdDrawIndirectCountKHR")
        BM_LOAD2(CmdDrawIndexedIndirectCount, "vkCmdDrawIndexedIndirectCount")
        BM_LOAD2(CmdDrawIndexedIndirectCountKHR, "vkCmdDrawIndexedIndirectCountKHR")
        BM_LOAD2(CmdCopyBuffer2KHR, "vkCmdCopyBuffer2KHR")
        BM_LOAD2(CmdCopyImage2, "vkCmdCopyImage2")
        BM_LOAD2(CmdCopyImage2KHR, "vkCmdCopyImage2KHR")
        BM_LOAD2(CmdCopyImageToBuffer2, "vkCmdCopyImageToBuffer2")
        BM_LOAD2(CmdCopyImageToBuffer2KHR, "vkCmdCopyImageToBuffer2KHR")
#undef BM_LOAD2
    }
    DeviceData* raw = d.get();
    {
        std::unique_lock l(g_lock);
        void* k = Key(*out);
        g_devices[k] = std::move(d);
        g_lastKey = k;
        g_lastDevice = raw;
    }
    if (arm) {
        const uint32_t family = ci->queueCreateInfoCount ? ci->pQueueCreateInfos[0].queueFamilyIndex : 0;
        CreateDummies(raw, pd, family);
    }
    return VK_SUCCESS;
}

VKAPI_ATTR VkResult VKAPI_CALL EnumeratePhysicalDevices(VkInstance instance, uint32_t* count, VkPhysicalDevice* out) {
    InstanceData* inst = FindInstance(instance);
    const VkResult r = inst->EnumeratePhysicalDevices(instance, count, out);
    if (out && r >= 0) {
        std::unique_lock l(g_lock);
        for (uint32_t i = 0; i < *count; ++i) g_physdevs[out[i]] = inst;
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyInstance(VkInstance instance, const VkAllocationCallbacks* alloc) {
    if (!instance) return;
    std::unique_ptr<InstanceData> owned;
    {
        std::unique_lock l(g_lock);
        auto it = g_instances.find(instance);
        if (it == g_instances.end()) return;
        owned = std::move(it->second);
        g_instances.erase(it);
        for (auto p = g_physdevs.begin(); p != g_physdevs.end();)
            p = p->second == owned.get() ? g_physdevs.erase(p) : std::next(p);
    }
    owned->DestroyInstance(instance, alloc);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateInstance(const VkInstanceCreateInfo* ci, const VkAllocationCallbacks* alloc,
                                              VkInstance* out) {
    InstanceChainInfo* link = nullptr;
    for (auto* s = static_cast<const VkBaseInStructure*>(ci->pNext); s; s = s->pNext) {
        if (static_cast<uint32_t>(s->sType) != kStLoaderInstanceInfo) continue;
        auto* info = reinterpret_cast<InstanceChainInfo*>(const_cast<VkBaseInStructure*>(s));
        if (info->function == 0) {
            link = info;
            break;
        }
    }
    PFN_vkGetInstanceProcAddr gipa;
    if (link) {
        gipa = link->u.pLayerInfo->pfnNextGetInstanceProcAddr;
        link->u.pLayerInfo = link->u.pLayerInfo->pNext;
    } else {
        gipa = SystemLoaderGipa();
        if (!gipa) return VK_ERROR_INITIALIZATION_FAILED;
    }
    VvlInstanceLink vLink{};
    InstanceChainInfo vChain{}, vData{};
    VkInstanceCreateInfo vci;
    bool vvl = false;
    if (!link && ValidationLayer()) {
        vLink = {nullptr, gipa, nullptr};
        vChain.sType = static_cast<VkStructureType>(kStLoaderInstanceInfo);
        vChain.pNext = ci->pNext;
        vChain.function = 0;
        vChain.u.pLayerInfo = reinterpret_cast<InstanceLink*>(&vLink);
        vData.sType = static_cast<VkStructureType>(kStLoaderInstanceInfo);
        vData.pNext = &vChain;
        vData.function = 1;
        vData.u.pfnSetInstanceLoaderData = reinterpret_cast<void*>(NoopSetLoaderData);
        vci = *ci;
        vci.pNext = &vData;
        ci = &vci;
        gipa = ValidationLayer()->gipa;
        vvl = true;
    }
    auto nextCreate = reinterpret_cast<PFN_vkCreateInstance>(gipa(VK_NULL_HANDLE, "vkCreateInstance"));
    if (!nextCreate) return VK_ERROR_INITIALIZATION_FAILED;
    const VkResult r = nextCreate(ci, alloc, out);
    if (r != VK_SUCCESS) return r;
    auto inst = std::make_unique<InstanceData>();
    inst->instance = *out;
    inst->proxy = link == nullptr;
    inst->nextGipa = gipa;
    inst->vvl = vvl;
#define BM_IGET(member, name) inst->member = reinterpret_cast<decltype(inst->member)>(gipa(*out, name));
    BM_IGET(DestroyInstance, "vkDestroyInstance")
    BM_IGET(EnumeratePhysicalDevices, "vkEnumeratePhysicalDevices")
    BM_IGET(GetProperties2, "vkGetPhysicalDeviceProperties2")
    BM_IGET(GetFeatures2, "vkGetPhysicalDeviceFeatures2")
    BM_IGET(GetMemoryProperties, "vkGetPhysicalDeviceMemoryProperties")
    BM_IGET(EnumerateDeviceExtensionProperties, "vkEnumerateDeviceExtensionProperties")
    BM_IGET(CreateDevice, "vkCreateDevice")
    BM_IGET(GetFeatures, "vkGetPhysicalDeviceFeatures")
    BM_IGET(GetFormatProperties, "vkGetPhysicalDeviceFormatProperties")
    BM_IGET(GetFormatProperties2, "vkGetPhysicalDeviceFormatProperties2")
    BM_IGET(GetImageFormatProperties, "vkGetPhysicalDeviceImageFormatProperties")
    BM_IGET(GetImageFormatProperties2, "vkGetPhysicalDeviceImageFormatProperties2")
#undef BM_IGET
    if (!inst->GetProperties2)
        inst->GetProperties2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(gipa(*out, "vkGetPhysicalDeviceProperties2KHR"));
    if (!inst->GetFeatures2)
        inst->GetFeatures2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(gipa(*out, "vkGetPhysicalDeviceFeatures2KHR"));
    InstanceData* raw = inst.get();
    {
        std::unique_lock l(g_lock);
        g_instances[*out] = std::move(inst);
    }
    if (raw->GetProperties2) ClassifyPhysicalDevices(raw);
    return VK_SUCCESS;
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetDeviceProcAddr(VkDevice device, const char* name);
VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetInstanceProcAddr(VkInstance instance, const char* name);

// Texel buffer views over maxTexelBufferElements are invalid (undefined: a GPU fault on Mali): logged.
VKAPI_ATTR VkResult VKAPI_CALL CreateBufferView(VkDevice device, const VkBufferViewCreateInfo* ci,
                                                const VkAllocationCallbacks* alloc, VkBufferView* out) {
    DeviceData* d = FindDevice(device);
    const uint32_t bpp = TexelBytes(ci->format);
    if (bpp && ci->range != VK_WHOLE_SIZE && ci->range / bpp > d->maxTexelElements) {
        const uint32_t n = d->bigTexelViews.fetch_add(1, std::memory_order_relaxed);
        if (n < 8 || (n & (n - 1)) == 0)
            Log("WARNING texel buffer view of %llu elements (format %u, %llu bytes) over maxTexelBufferElements %u (%u so far)",
                (unsigned long long)(ci->range / bpp), ci->format, (unsigned long long)ci->range, d->maxTexelElements, n + 1);
    }
    return d->CreateBufferView(device, ci, alloc, out);
}

struct NamedFn {
    const char* name;
    PFN_vkVoidFunction fn;
};
#define BM_FN(name, fn) {name, reinterpret_cast<PFN_vkVoidFunction>(fn)}

// Device commands intercepted on an active device. `always`: returned even when the driver lacks the command.
struct DeviceFn {
    const char* name;
    PFN_vkVoidFunction fn;
    bool always;
};
const DeviceFn kDeviceFns[] = {
    {"vkCmdPushDescriptorSetKHR", reinterpret_cast<PFN_vkVoidFunction>(CmdPushDescriptorSetKHR), true},
    {"vkCmdPushDescriptorSet", reinterpret_cast<PFN_vkVoidFunction>(CmdPushDescriptorSetKHR), true},
    {"vkCmdPushDescriptorSetWithTemplateKHR", reinterpret_cast<PFN_vkVoidFunction>(CmdPushDescriptorSetWithTemplateKHR), true},
    {"vkCmdPushDescriptorSetWithTemplate", reinterpret_cast<PFN_vkVoidFunction>(CmdPushDescriptorSetWithTemplateKHR), true},
    {"vkDestroyDevice", reinterpret_cast<PFN_vkVoidFunction>(DestroyDevice), false},

    {"vkCreateDescriptorSetLayout", reinterpret_cast<PFN_vkVoidFunction>(CreateDescriptorSetLayout), false},
    {"vkDestroyDescriptorSetLayout", reinterpret_cast<PFN_vkVoidFunction>(DestroyDescriptorSetLayout), false},
    {"vkCreatePipelineLayout", reinterpret_cast<PFN_vkVoidFunction>(CreatePipelineLayout), false},
    {"vkDestroyPipelineLayout", reinterpret_cast<PFN_vkVoidFunction>(DestroyPipelineLayout), false},
    {"vkAllocateDescriptorSets", reinterpret_cast<PFN_vkVoidFunction>(AllocateDescriptorSets), false},
    {"vkFreeDescriptorSets", reinterpret_cast<PFN_vkVoidFunction>(FreeDescriptorSets), false},
    {"vkResetDescriptorPool", reinterpret_cast<PFN_vkVoidFunction>(ResetDescriptorPool), false},
    {"vkDestroyDescriptorPool", reinterpret_cast<PFN_vkVoidFunction>(DestroyDescriptorPool), false},
    {"vkUpdateDescriptorSets", reinterpret_cast<PFN_vkVoidFunction>(UpdateDescriptorSets), false},
    {"vkCreateDescriptorUpdateTemplate", reinterpret_cast<PFN_vkVoidFunction>(CreateDescriptorUpdateTemplate), false},
    {"vkCreateDescriptorUpdateTemplateKHR", reinterpret_cast<PFN_vkVoidFunction>(CreateDescriptorUpdateTemplate), false},
    {"vkDestroyDescriptorUpdateTemplate", reinterpret_cast<PFN_vkVoidFunction>(DestroyDescriptorUpdateTemplate), false},
    {"vkDestroyDescriptorUpdateTemplateKHR", reinterpret_cast<PFN_vkVoidFunction>(DestroyDescriptorUpdateTemplate), false},
    {"vkCmdBindVertexBuffers", reinterpret_cast<PFN_vkVoidFunction>(CmdBindVertexBuffers), false},
    {"vkCmdBindVertexBuffers2", reinterpret_cast<PFN_vkVoidFunction>(CmdBindVertexBuffers2), false},
    {"vkCmdBindVertexBuffers2EXT", reinterpret_cast<PFN_vkVoidFunction>(CmdBindVertexBuffers2EXT), false},
    {"vkCreateShaderModule", reinterpret_cast<PFN_vkVoidFunction>(CreateShaderModule), false},
    {"vkDestroyShaderModule", reinterpret_cast<PFN_vkVoidFunction>(DestroyShaderModule), false},
    {"vkCreateGraphicsPipelines", reinterpret_cast<PFN_vkVoidFunction>(CreateGraphicsPipelines), false},
    {"vkCreateComputePipelines", reinterpret_cast<PFN_vkVoidFunction>(CreateComputePipelines), false},
    {"vkAllocateCommandBuffers", reinterpret_cast<PFN_vkVoidFunction>(AllocateCommandBuffers), false},
    {"vkFreeCommandBuffers", reinterpret_cast<PFN_vkVoidFunction>(FreeCommandBuffers), false},
    {"vkBeginCommandBuffer", reinterpret_cast<PFN_vkVoidFunction>(BeginCommandBuffer), false},
    {"vkEndCommandBuffer", reinterpret_cast<PFN_vkVoidFunction>(EndCommandBuffer), false},
    {"vkResetCommandBuffer", reinterpret_cast<PFN_vkVoidFunction>(ResetCommandBuffer), false},
    {"vkResetCommandPool", reinterpret_cast<PFN_vkVoidFunction>(ResetCommandPool), false},
    {"vkDestroyCommandPool", reinterpret_cast<PFN_vkVoidFunction>(DestroyCommandPool), false},
    {"vkCmdBindPipeline", reinterpret_cast<PFN_vkVoidFunction>(CmdBindPipeline), false},
    {"vkCmdBindDescriptorSets", reinterpret_cast<PFN_vkVoidFunction>(CmdBindDescriptorSets), false},
    {"vkCreateBuffer", reinterpret_cast<PFN_vkVoidFunction>(CreateBuffer), false},
    {"vkCreateImage", reinterpret_cast<PFN_vkVoidFunction>(CreateImage), false},
    {"vkDestroyImage", reinterpret_cast<PFN_vkVoidFunction>(DestroyImage), false},
    {"vkCreateImageView", reinterpret_cast<PFN_vkVoidFunction>(CreateImageView), false},
    {"vkCreateBufferView", reinterpret_cast<PFN_vkVoidFunction>(CreateBufferView), false},
    {"vkCmdCopyBufferToImage", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyBufferToImage), false},
    {"vkCmdCopyBufferToImage2", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyBufferToImage2), false},
    {"vkCmdCopyBufferToImage2KHR", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyBufferToImage2KHR), false},
    {"vkCmdCopyImage", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyImage), false},
    {"vkCmdCopyImageToBuffer", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyImageToBuffer), false},
};

VKAPI_ATTR void VKAPI_CALL DestroyImageView(VkDevice device, VkImageView v, const VkAllocationCallbacks* a) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        d->viewRecs.erase(v);
    }
    d->DestroyImageView(device, v, a);
}

// The GPU marks' hooks: only with BONFIRE_MALI_MARKS=1.
const DeviceFn kMarkFns[] = {
    {"vkCreateSampler", reinterpret_cast<PFN_vkVoidFunction>(CreateSamplerCapped), false},
    {"vkCmdCopyBuffer", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyBuffer), false},
    {"vkCmdCopyBuffer2", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyBuffer2), false},
    {"vkCmdCopyBuffer2KHR", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyBuffer2), false},
    {"vkCmdCopyImage2", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyImage2), false},
    {"vkCmdCopyImage2KHR", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyImage2), false},
    {"vkCmdCopyImageToBuffer2", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyImageToBuffer2), false},
    {"vkCmdCopyImageToBuffer2KHR", reinterpret_cast<PFN_vkVoidFunction>(CmdCopyImageToBuffer2), false},
    {"vkCmdClearColorImage", reinterpret_cast<PFN_vkVoidFunction>(CmdClearColorImage), false},
    {"vkCmdClearDepthStencilImage", reinterpret_cast<PFN_vkVoidFunction>(CmdClearDepthStencilImage), false},
    {"vkCmdFillBuffer", reinterpret_cast<PFN_vkVoidFunction>(CmdFillBuffer), false},
    {"vkCmdUpdateBuffer", reinterpret_cast<PFN_vkVoidFunction>(CmdUpdateBuffer), false},
    {"vkCmdBlitImage", reinterpret_cast<PFN_vkVoidFunction>(CmdBlitImage), false},
    {"vkCmdDispatch", reinterpret_cast<PFN_vkVoidFunction>(CmdDispatchMarked), false},
    {"vkCmdDispatchIndirect", reinterpret_cast<PFN_vkVoidFunction>(CmdDispatchIndirect), false},
};

// Per-draw marks: BONFIRE_MALI_MARKS=2.
const DeviceFn kDrawMarkFns[] = {
    {"vkCmdDraw", reinterpret_cast<PFN_vkVoidFunction>(CmdDraw), false},
    {"vkCmdBindIndexBuffer", reinterpret_cast<PFN_vkVoidFunction>(CmdBindIndexBuffer), false},
    {"vkCmdDrawIndexed", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndexed), false},
    {"vkCmdDrawIndirect", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndirect), false},
    {"vkCmdDrawIndexedIndirect", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndexedIndirect), false},
    {"vkCmdDrawIndirectCount", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndirectCount), false},
    {"vkCmdDrawIndirectCountKHR", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndirectCount), false},
    {"vkCmdDrawIndexedIndirectCount", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndexedIndirectCount), false},
    {"vkCmdDrawIndexedIndirectCountKHR", reinterpret_cast<PFN_vkVoidFunction>(CmdDrawIndexedIndirectCount), false},
};

// The pass dump's hooks: only with BONFIRE_MALI_DUMP_DIR.
const DeviceFn kDumpFns[] = {
    {"vkCmdBeginRendering", reinterpret_cast<PFN_vkVoidFunction>(CmdBeginRendering), false},
    {"vkCmdBeginRenderingKHR", reinterpret_cast<PFN_vkVoidFunction>(CmdBeginRenderingKHR), false},
    {"vkCmdEndRendering", reinterpret_cast<PFN_vkVoidFunction>(CmdEndRendering), false},
    {"vkCmdEndRenderingKHR", reinterpret_cast<PFN_vkVoidFunction>(CmdEndRenderingKHR), false},
    {"vkDestroyImageView", reinterpret_cast<PFN_vkVoidFunction>(DestroyImageView), false},
    {"vkQueueSubmit", reinterpret_cast<PFN_vkVoidFunction>(QueueSubmit), false},
    {"vkQueueSubmit2", reinterpret_cast<PFN_vkVoidFunction>(QueueSubmit2), false},
    {"vkQueueSubmit2KHR", reinterpret_cast<PFN_vkVoidFunction>(QueueSubmit2KHR), false},
};

VKAPI_ATTR VkResult VKAPI_CALL NoopSetDebugUtilsObjectNameEXT(VkDevice, const VkDebugUtilsObjectNameInfoEXT*) {
    return VK_SUCCESS;
}
VKAPI_ATTR VkResult VKAPI_CALL NoopSetDebugUtilsObjectTagEXT(VkDevice, const VkDebugUtilsObjectTagInfoEXT*) {
    return VK_SUCCESS;
}
VKAPI_ATTR void VKAPI_CALL NoopCmdDebugUtilsLabelEXT(VkCommandBuffer, const VkDebugUtilsLabelEXT*) {}
VKAPI_ATTR void VKAPI_CALL NoopCmdEndDebugUtilsLabelEXT(VkCommandBuffer) {}
VKAPI_ATTR void VKAPI_CALL NoopQueueDebugUtilsLabelEXT(VkQueue, const VkDebugUtilsLabelEXT*) {}
VKAPI_ATTR void VKAPI_CALL NoopQueueEndDebugUtilsLabelEXT(VkQueue) {}

PFN_vkVoidFunction DebugUtilsFallback(const char* name) {
    static const NamedFn kDebugFns[] = {
        BM_FN("vkSetDebugUtilsObjectNameEXT", NoopSetDebugUtilsObjectNameEXT),
        BM_FN("vkSetDebugUtilsObjectTagEXT", NoopSetDebugUtilsObjectTagEXT),
        BM_FN("vkCmdBeginDebugUtilsLabelEXT", NoopCmdDebugUtilsLabelEXT),
        BM_FN("vkCmdEndDebugUtilsLabelEXT", NoopCmdEndDebugUtilsLabelEXT),
        BM_FN("vkCmdInsertDebugUtilsLabelEXT", NoopCmdDebugUtilsLabelEXT),
        BM_FN("vkQueueBeginDebugUtilsLabelEXT", NoopQueueDebugUtilsLabelEXT),
        BM_FN("vkQueueEndDebugUtilsLabelEXT", NoopQueueEndDebugUtilsLabelEXT),
        BM_FN("vkQueueInsertDebugUtilsLabelEXT", NoopQueueDebugUtilsLabelEXT),
    };
    for (const auto& f : kDebugFns)
        if (std::strcmp(f.name, name) == 0) return f.fn;
    return nullptr;
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetDeviceProcAddr(VkDevice device, const char* name) {
    if (std::strcmp(name, "vkGetDeviceProcAddr") == 0) return reinterpret_cast<PFN_vkVoidFunction>(GetDeviceProcAddr);
    DeviceData* d = device ? FindDevice(device) : nullptr;
    if (!d) return nullptr;
    PFN_vkVoidFunction next = d->nextGdpa(device, name);
    if (!d->active) return next;
    for (const auto& f : kDeviceFns)
        if (std::strcmp(f.name, name) == 0) return (next || f.always) ? f.fn : nullptr;
    if (DumpDir() || Marks() || GpuTime())
        for (const auto& f : kDumpFns)
            if (std::strcmp(f.name, name) == 0) return next ? f.fn : nullptr;
    if (Marks() || GpuTime() || std::getenv("BONFIRE_MALI_MAX_ANISO"))
        for (const auto& f : kMarkFns)
            if (std::strcmp(f.name, name) == 0) return next ? f.fn : nullptr;
    if (DrawMarks())
        for (const auto& f : kDrawMarkFns)
            if (std::strcmp(f.name, name) == 0) return next ? f.fn : nullptr;
    if (!next)
        if (PFN_vkVoidFunction fb = DebugUtilsFallback(name)) return fb;
    return next;
}

PFN_vkVoidFunction ProxyGlobal(const char* name) {
    PFN_vkGetInstanceProcAddr sys = SystemLoaderGipa();
    return sys ? sys(VK_NULL_HANDLE, name) : nullptr;
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetInstanceProcAddr(VkInstance instance, const char* name) {
    if (!name) return nullptr;
    if (std::strcmp(name, "vkGetInstanceProcAddr") == 0) return reinterpret_cast<PFN_vkVoidFunction>(GetInstanceProcAddr);
    if (std::strcmp(name, "vkCreateInstance") == 0) return reinterpret_cast<PFN_vkVoidFunction>(CreateInstance);
    if (instance == VK_NULL_HANDLE) return ProxyGlobal(name); // global commands: the system loader's
    InstanceData* inst = FindInstance(instance);
    if (!inst) return nullptr;
    static const NamedFn kAlways[] = {
        BM_FN("vkDestroyInstance", DestroyInstance),
        BM_FN("vkCreateDevice", CreateDevice), // layer mode: the chain must advance even when passing through
        BM_FN("vkEnumeratePhysicalDevices", EnumeratePhysicalDevices),
        BM_FN("vkGetDeviceProcAddr", GetDeviceProcAddr),
    };
    for (const auto& f : kAlways)
        if (std::strcmp(f.name, name) == 0) return f.fn;
    PFN_vkVoidFunction next = inst->nextGipa(instance, name);
    if (!inst->anyArm) return next;
    static const NamedFn kArm[] = {
        BM_FN("vkEnumerateDeviceExtensionProperties", EnumerateDeviceExtensionProperties),
        BM_FN("vkGetPhysicalDeviceFeatures2", GetPhysicalDeviceFeatures2),
        BM_FN("vkGetPhysicalDeviceFeatures2KHR", GetPhysicalDeviceFeatures2),
        BM_FN("vkGetPhysicalDeviceProperties2", GetPhysicalDeviceProperties2),
        BM_FN("vkGetPhysicalDeviceProperties2KHR", GetPhysicalDeviceProperties2),
        BM_FN("vkGetPhysicalDeviceFeatures", GetPhysicalDeviceFeatures),
        BM_FN("vkGetPhysicalDeviceFormatProperties", GetPhysicalDeviceFormatProperties),
        BM_FN("vkGetPhysicalDeviceFormatProperties2", GetPhysicalDeviceFormatProperties2),
        BM_FN("vkGetPhysicalDeviceFormatProperties2KHR", GetPhysicalDeviceFormatProperties2),
        BM_FN("vkGetPhysicalDeviceImageFormatProperties", GetPhysicalDeviceImageFormatProperties),
        BM_FN("vkGetPhysicalDeviceImageFormatProperties2", GetPhysicalDeviceImageFormatProperties2),
        BM_FN("vkGetPhysicalDeviceImageFormatProperties2KHR", GetPhysicalDeviceImageFormatProperties2),
    };
    for (const auto& f : kArm)
        if (std::strcmp(f.name, name) == 0) return f.fn;
    // Device commands fetched through the instance: ours (they forward per device).
    for (const auto& f : kDeviceFns)
        if (std::strcmp(f.name, name) == 0) return (next || f.always) ? f.fn : nullptr;
    if (!next)
        if (PFN_vkVoidFunction fb = DebugUtilsFallback(name)) return fb;
    return next;
}

const VkLayerProperties kLayerProps = {"VK_LAYER_BONFIRE_mali", VK_MAKE_API_VERSION(0, 1, 3, 247), 1,
                                       "Bonfire: push descriptor / nullDescriptor / divisor emulation for the Arm Mali driver"};

VkResult LayerProps(uint32_t* count, VkLayerProperties* out) {
    if (!out) {
        *count = 1;
        return VK_SUCCESS;
    }
    if (*count < 1) return VK_INCOMPLETE;
    *out = kLayerProps;
    *count = 1;
    return VK_SUCCESS;
}

} // namespace

// ---- exports: Android layer library interface (and the BB_VULKAN_DRIVER direct-driver entry) ----
BM_EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateInstanceLayerProperties(uint32_t* count, VkLayerProperties* out) {
    return LayerProps(count, out);
}
BM_EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateInstanceExtensionProperties(const char* layerName, uint32_t* count,
                                                                                VkExtensionProperties* out) {
    if (!layerName || std::strcmp(layerName, kLayerName) != 0) return VK_ERROR_LAYER_NOT_PRESENT;
    *count = 0;
    return VK_SUCCESS;
}
BM_EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateDeviceLayerProperties(VkPhysicalDevice, uint32_t* count,
                                                                          VkLayerProperties* out) {
    return LayerProps(count, out);
}
BM_EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateDeviceExtensionProperties(VkPhysicalDevice pd, const char* layerName,
                                                                              uint32_t* count, VkExtensionProperties* out) {
    if (!layerName || std::strcmp(layerName, kLayerName) != 0) {
        if (pd && FindPhys(pd)) return EnumerateDeviceExtensionProperties(pd, layerName, count, out);
        return VK_ERROR_LAYER_NOT_PRESENT;
    }
    return EnumerateDeviceExtensionProperties(pd, layerName, count, out);
}
BM_EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance instance, const char* name) {
    return GetInstanceProcAddr(instance, name);
}
BM_EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice device, const char* name) {
    return GetDeviceProcAddr(device, name);
}
BM_EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL VK_LAYER_BONFIRE_maliGetInstanceProcAddr(VkInstance instance, const char* name) {
    return GetInstanceProcAddr(instance, name);
}
BM_EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL VK_LAYER_BONFIRE_maliGetDeviceProcAddr(VkDevice device, const char* name) {
    return GetDeviceProcAddr(device, name);
}
