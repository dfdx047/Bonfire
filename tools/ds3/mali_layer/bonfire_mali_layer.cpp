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
//
// Two ways to load it:
//  - as an Android layer (GPU debug layers, or a loader that finds libVkLayer_bonfire_mali.so): the loader's
//    chain info (VkLayerInstanceCreateInfo / VkLayerDeviceCreateInfo) gives the next layer;
//  - as a "driver" for the DS3 runtime's direct-driver path (BB_VULKAN_DRIVER=/path/libVkLayer_bonfire_mali.so,
//    gpu/shim/vk_driver_loader.cpp): no chain info, so it sits above the system loader, dlopen("libvulkan.so").
//    This is the mode the game process (bb-probe, a native child of the app) needs: the Android loader only
//    discovers layers in an app process (GraphicsEnv layer paths) or on userdebug builds.
// Environment: BONFIRE_MALI_LAYER=0 passes everything through; =force treats any driver as Arm (tests).

#include <vulkan/vulkan.h>

#include <android/log.h>
#include <dlfcn.h>

#include <algorithm>
#include <atomic>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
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
    bool anyArm = false;
    PFN_vkGetInstanceProcAddr nextGipa = nullptr;
    PFN_vkDestroyInstance DestroyInstance = nullptr;
    PFN_vkEnumeratePhysicalDevices EnumeratePhysicalDevices = nullptr;
    PFN_vkGetPhysicalDeviceProperties2 GetProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceFeatures2 GetFeatures2 = nullptr;
    PFN_vkGetPhysicalDeviceMemoryProperties GetMemoryProperties = nullptr;
    PFN_vkEnumerateDeviceExtensionProperties EnumerateDeviceExtensionProperties = nullptr;
    PFN_vkCreateDevice CreateDevice = nullptr;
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
struct CbState {
    VkCommandPool cmdPool = VK_NULL_HANDLE;
    std::vector<VkDescriptorPool> pools;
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
    X(BindImageMemory) X(MapMemory)
#define BM_MEMBER(name) PFN_vk##name name = nullptr;
    BM_DEVICE_FUNCS(BM_MEMBER)
#undef BM_MEMBER
    PFN_vkCmdBindVertexBuffers2 CmdBindVertexBuffers2EXT = nullptr;
    PFN_vkCreateDescriptorUpdateTemplate CreateDescriptorUpdateTemplateKHR = nullptr;

    std::mutex mtx;
    std::unordered_map<VkDescriptorSetLayout, LayoutInfo> layouts;
    std::unordered_map<VkPipelineLayout, std::vector<VkDescriptorSetLayout>> pipelineLayouts;
    std::unordered_map<VkShaderModule, std::vector<ReflEntry>> modules;
    std::unordered_map<VkDescriptorSet, VkDescriptorSetLayout> sets;
    std::unordered_map<VkDescriptorPool, std::vector<VkDescriptorSet>> poolSets;
    std::unordered_map<VkDescriptorUpdateTemplate, TemplateInfo> pushTemplates;
    std::unordered_map<VkCommandBuffer, CbState> cbs;
    std::vector<VkDescriptorPool> freePools;
    uint32_t poolsCreated = 0;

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

VKAPI_ATTR VkResult VKAPI_CALL CreateShaderModule(VkDevice device, const VkShaderModuleCreateInfo* ci,
                                                  const VkAllocationCallbacks* alloc, VkShaderModule* out) {
    DeviceData* d = FindDevice(device);
    const VkResult r = d->CreateShaderModule(device, ci, alloc, out);
    if (r == VK_SUCCESS) {
        auto refl = ReflectSpirv(ci->pCode, ci->codeSize / 4);
        std::lock_guard l(d->mtx);
        d->modules[*out] = std::move(refl);
    }
    return r;
}

VKAPI_ATTR void VKAPI_CALL DestroyShaderModule(VkDevice device, VkShaderModule m, const VkAllocationCallbacks* a) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        d->modules.erase(m);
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
    }
    if (!refl) return;
    for (const auto& e : *refl) {
        if (e.set >= pl->second.size()) continue;
        auto li = d->layouts.find(pl->second[e.set]);
        if (li != d->layouts.end()) li->second.images.emplace(e.binding, e.info);
    }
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
    return d->CreateGraphicsPipelines(device, cache, n, cis, alloc, out);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateComputePipelines(VkDevice device, VkPipelineCache cache, uint32_t n,
                                                      const VkComputePipelineCreateInfo* cis,
                                                      const VkAllocationCallbacks* alloc, VkPipeline* out) {
    DeviceData* d = FindDevice(device);
    {
        std::lock_guard l(d->mtx);
        for (uint32_t i = 0; i < n; ++i) NoteStageLocked(d, cis[i].layout, cis[i].stage);
    }
    return d->CreateComputePipelines(device, cache, n, cis, alloc, out);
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

VKAPI_ATTR VkResult VKAPI_CALL BeginCommandBuffer(VkCommandBuffer cb, const VkCommandBufferBeginInfo* bi) {
    DeviceData* d = FindDevice(cb);
    {
        std::lock_guard l(d->mtx);
        auto it = d->cbs.find(cb);
        if (it != d->cbs.end() && !it->second.pools.empty()) RecycleLocked(d, it->second);
    }
    return d->BeginCommandBuffer(cb, bi);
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
        r = nextCreate(pd, &copy, alloc, out);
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
    auto nextCreate = reinterpret_cast<PFN_vkCreateInstance>(gipa(VK_NULL_HANDLE, "vkCreateInstance"));
    if (!nextCreate) return VK_ERROR_INITIALIZATION_FAILED;
    const VkResult r = nextCreate(ci, alloc, out);
    if (r != VK_SUCCESS) return r;
    auto inst = std::make_unique<InstanceData>();
    inst->instance = *out;
    inst->proxy = link == nullptr;
    inst->nextGipa = gipa;
#define BM_IGET(member, name) inst->member = reinterpret_cast<decltype(inst->member)>(gipa(*out, name));
    BM_IGET(DestroyInstance, "vkDestroyInstance")
    BM_IGET(EnumeratePhysicalDevices, "vkEnumeratePhysicalDevices")
    BM_IGET(GetProperties2, "vkGetPhysicalDeviceProperties2")
    BM_IGET(GetFeatures2, "vkGetPhysicalDeviceFeatures2")
    BM_IGET(GetMemoryProperties, "vkGetPhysicalDeviceMemoryProperties")
    BM_IGET(EnumerateDeviceExtensionProperties, "vkEnumerateDeviceExtensionProperties")
    BM_IGET(CreateDevice, "vkCreateDevice")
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
    {"vkResetCommandBuffer", reinterpret_cast<PFN_vkVoidFunction>(ResetCommandBuffer), false},
    {"vkResetCommandPool", reinterpret_cast<PFN_vkVoidFunction>(ResetCommandPool), false},
    {"vkDestroyCommandPool", reinterpret_cast<PFN_vkVoidFunction>(DestroyCommandPool), false},
};

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetDeviceProcAddr(VkDevice device, const char* name) {
    if (std::strcmp(name, "vkGetDeviceProcAddr") == 0) return reinterpret_cast<PFN_vkVoidFunction>(GetDeviceProcAddr);
    DeviceData* d = device ? FindDevice(device) : nullptr;
    if (!d) return nullptr;
    PFN_vkVoidFunction next = d->nextGdpa(device, name);
    if (!d->active) return next;
    for (const auto& f : kDeviceFns)
        if (std::strcmp(f.name, name) == 0) return (next || f.always) ? f.fn : nullptr;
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
    };
    for (const auto& f : kArm)
        if (std::strcmp(f.name, name) == 0) return f.fn;
    // Device commands fetched through the instance: ours (they forward per device).
    for (const auto& f : kDeviceFns)
        if (std::strcmp(f.name, name) == 0) return (next || f.always) ? f.fn : nullptr;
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
