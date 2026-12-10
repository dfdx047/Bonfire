// SPDX-License-Identifier: GPL-3.0-or-later
// Bonfire: rect list test for VkLayer_bonfire_mali. Draws one rect (3 vertices, patch list) through the
// renderer's own rect-list stages (vertex, tessellation control and evaluation SPIR-V captured from the game with
// BONFIRE_MALI_SPV_DIR) and a solid colour fragment shader into a 64x64 RGBA8 target, then counts the pixels.
// usage: recttest <libVkLayer_bonfire_mali.so | system> vs.spv tcs.spv tes.spv [topology: patch|tri]
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

static const uint32_t spv_fs[] = {
#include "recttest_frag.spv.inc"
};
static PFN_vkGetInstanceProcAddr gipa;
static PFN_vkGetDeviceProcAddr gdpa;
#define IF(i, n) ((PFN_##n)gipa(i, #n))
#define DF(d, n) ((PFN_##n)gdpa(d, #n))
#define CHECK(x) do { VkResult r_ = (x); if (r_ != VK_SUCCESS) { printf("FAIL %s = %d\n", #x, r_); return 1; } } while (0)

static uint32_t* load(const char* path, size_t* size) {
    FILE* f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    *size = (size_t)ftell(f);
    fseek(f, 0, SEEK_SET);
    uint32_t* p = malloc(*size);
    if (fread(p, 1, *size, f) != *size) { fclose(f); return NULL; }
    fclose(f);
    return p;
}

int main(int argc, char** argv) {
    if (argc < 5) { printf("usage: recttest <layer|system> vs tcs tes [patch|tri]\n"); return 1; }
    const int tri = argc > 5 && strcmp(argv[5], "tri") == 0;
    void* h = dlopen(strcmp(argv[1], "system") == 0 ? "libvulkan.so" : argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!h) { printf("dlopen: %s\n", dlerror()); return 1; }
    gipa = (PFN_vkGetInstanceProcAddr)dlsym(h, "vkGetInstanceProcAddr");
    VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO, NULL, "recttest", 1, "bonfire", 1, VK_API_VERSION_1_3};
    VkInstanceCreateInfo ici = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, NULL, 0, &app};
    VkInstance inst;
    CHECK(((PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance"))(&ici, NULL, &inst));
    uint32_t n = 1;
    VkPhysicalDevice pd;
    IF(inst, vkEnumeratePhysicalDevices)(inst, &n, &pd);
    gdpa = IF(inst, vkGetDeviceProcAddr);
    VkPhysicalDeviceVulkan13Features v13 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
    v13.dynamicRendering = VK_TRUE;
    VkPhysicalDeviceVulkan12Features v12 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, &v13};
    VkPhysicalDeviceVulkan11Features v11h = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES, &v12};
    VkPhysicalDeviceFeatures2 have = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &v11h};
    IF(inst, vkGetPhysicalDeviceFeatures2)(pd, &have);
    // The captured shaders declare what the renderer enables: take every supported core feature.
    v13.dynamicRendering = VK_TRUE;
    have.features.textureCompressionBC = VK_FALSE;
    have.features.robustBufferAccess = VK_FALSE;
    v13.robustImageAccess = VK_FALSE;
    float prio = 1.0f;
    VkDeviceQueueCreateInfo qci = {VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, NULL, 0, 0, 1, &prio};
    VkDeviceCreateInfo dci = {VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, &have, 0, 1, &qci};
    VkDevice dev;
    CHECK(IF(inst, vkCreateDevice)(pd, &dci, NULL, &dev));

    // Set 0: binding 3 = the vertex shader's clip_planes storage buffer (declared, unread).
    VkDescriptorSetLayoutBinding b = {3, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_ALL_GRAPHICS};
    VkDescriptorSetLayoutCreateInfo dslci = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL, 0, 1, &b};
    VkDescriptorSetLayout dsl;
    CHECK(DF(dev, vkCreateDescriptorSetLayout)(dev, &dslci, NULL, &dsl));
    VkPushConstantRange pcr = {VK_SHADER_STAGE_ALL_GRAPHICS, 0, 128};
    VkPipelineLayoutCreateInfo plci = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &dsl, 1, &pcr};
    VkPipelineLayout pl;
    CHECK(DF(dev, vkCreatePipelineLayout)(dev, &plci, NULL, &pl));
    VkShaderModule mods[4];
    const VkShaderStageFlagBits st[4] = {VK_SHADER_STAGE_VERTEX_BIT, VK_SHADER_STAGE_TESSELLATION_CONTROL_BIT,
                                         VK_SHADER_STAGE_TESSELLATION_EVALUATION_BIT, VK_SHADER_STAGE_FRAGMENT_BIT};
    for (int i = 0; i < 4; ++i) {
        size_t size = sizeof(spv_fs);
        const uint32_t* code = i == 3 ? spv_fs : load(argv[2 + i], &size);
        if (!code) { printf("cannot read %s\n", argv[2 + i]); return 1; }
        VkShaderModuleCreateInfo smci = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, size, code};
        CHECK(DF(dev, vkCreateShaderModule)(dev, &smci, NULL, &mods[i]));
    }
    VkPipelineShaderStageCreateInfo stages[4];
    uint32_t ns = 0;
    for (int i = 0; i < 4; ++i) {
        if (tri && (i == 1 || i == 2)) continue;
        VkPipelineShaderStageCreateInfo s = {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, st[i], mods[i], "main"};
        stages[ns++] = s;
    }
    VkPipelineVertexInputStateCreateInfo vi = {VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo ia = {VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, NULL, 0,
                                                 tri ? VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST : VK_PRIMITIVE_TOPOLOGY_PATCH_LIST};
    VkPipelineTessellationStateCreateInfo ts = {VK_STRUCTURE_TYPE_PIPELINE_TESSELLATION_STATE_CREATE_INFO, NULL, 0, 3};
    VkViewport vp = {0, 0, 64, 64, 0, 1};
    VkRect2D sc = {{0, 0}, {64, 64}};
    VkPipelineViewportStateCreateInfo vps = {VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, NULL, 0, 1, &vp, 1, &sc};
    VkPipelineRasterizationStateCreateInfo rs = {VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    rs.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo ms = {VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO, NULL, 0, VK_SAMPLE_COUNT_1_BIT};
    VkPipelineColorBlendAttachmentState cba = {0};
    cba.colorWriteMask = 0xf;
    VkPipelineColorBlendStateCreateInfo cbs = {VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO, NULL, 0, 0, 0, 1, &cba};
    VkFormat fmt = VK_FORMAT_R8G8B8A8_UNORM;
    VkPipelineRenderingCreateInfo prci = {VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO, NULL, 0, 1, &fmt};
    VkGraphicsPipelineCreateInfo gp = {VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, &prci, 0, ns, stages, &vi, &ia,
                                       tri ? NULL : &ts, &vps, &rs, &ms, NULL, &cbs, NULL, pl};
    VkPipeline pipe;
    CHECK(DF(dev, vkCreateGraphicsPipelines)(dev, VK_NULL_HANDLE, 1, &gp, NULL, &pipe));

    VkImageCreateInfo ic = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, NULL, 0, VK_IMAGE_TYPE_2D, fmt, {64, 64, 1}, 1, 1,
                            VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_TILING_OPTIMAL,
                            VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT};
    VkImage img;
    CHECK(DF(dev, vkCreateImage)(dev, &ic, NULL, &img));
    VkPhysicalDeviceMemoryProperties mp;
    IF(inst, vkGetPhysicalDeviceMemoryProperties)(pd, &mp);
    VkMemoryRequirements r;
    DF(dev, vkGetImageMemoryRequirements)(dev, img, &r);
    uint32_t t = 0;
    while (!(r.memoryTypeBits & (1u << t))) ++t;
    VkMemoryAllocateInfo mai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, r.size, t};
    VkDeviceMemory imem;
    CHECK(DF(dev, vkAllocateMemory)(dev, &mai, NULL, &imem));
    CHECK(DF(dev, vkBindImageMemory)(dev, img, imem, 0));
    VkImageViewCreateInfo vc = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, NULL, 0, img, VK_IMAGE_VIEW_TYPE_2D, fmt, {0},
                                {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
    VkImageView view;
    CHECK(DF(dev, vkCreateImageView)(dev, &vc, NULL, &view));
    VkBufferCreateInfo bci = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, NULL, 0, 64 * 64 * 4 + 256,
                              VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT};
    VkBuffer buf;
    CHECK(DF(dev, vkCreateBuffer)(dev, &bci, NULL, &buf));
    DF(dev, vkGetBufferMemoryRequirements)(dev, buf, &r);
    t = 0;
    while (!((r.memoryTypeBits & (1u << t)) && (mp.memoryTypes[t].propertyFlags & 6) == 6)) ++t;
    VkMemoryAllocateInfo bai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, r.size, t};
    VkDeviceMemory bmem;
    CHECK(DF(dev, vkAllocateMemory)(dev, &bai, NULL, &bmem));
    CHECK(DF(dev, vkBindBufferMemory)(dev, buf, bmem, 0));
    uint8_t* map;
    CHECK(DF(dev, vkMapMemory)(dev, bmem, 0, VK_WHOLE_SIZE, 0, (void**)&map));
    memset(map, 0, (size_t)bci.size);

    VkDescriptorPoolSize ps = {VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1};
    VkDescriptorPoolCreateInfo dpci = {VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, NULL, 0, 1, 1, &ps};
    VkDescriptorPool dp;
    CHECK(DF(dev, vkCreateDescriptorPool)(dev, &dpci, NULL, &dp));
    VkDescriptorSetAllocateInfo dsai = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, NULL, dp, 1, &dsl};
    VkDescriptorSet set;
    CHECK(DF(dev, vkAllocateDescriptorSets)(dev, &dsai, &set));
    VkDescriptorBufferInfo dbi = {buf, 64 * 64 * 4, 256};
    VkWriteDescriptorSet wr = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, set, 3, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, NULL, &dbi};
    DF(dev, vkUpdateDescriptorSets)(dev, 1, &wr, 0, NULL);

    VkCommandPoolCreateInfo cpi = {VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, NULL, 0, 0};
    VkCommandPool cp;
    CHECK(DF(dev, vkCreateCommandPool)(dev, &cpi, NULL, &cp));
    VkCommandBufferAllocateInfo cbai = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, NULL, cp, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
    VkCommandBuffer cb;
    CHECK(DF(dev, vkAllocateCommandBuffers)(dev, &cbai, &cb));
    VkCommandBufferBeginInfo bi = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    CHECK(DF(dev, vkBeginCommandBuffer)(cb, &bi));
    VkImageMemoryBarrier ib = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, NULL, 0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
                               VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_QUEUE_FAMILY_IGNORED,
                               VK_QUEUE_FAMILY_IGNORED, img, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
    DF(dev, vkCmdPipelineBarrier)(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, 0, NULL, 0, NULL, 1, &ib);
    VkRenderingAttachmentInfo att = {VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO, NULL, view,
                                     VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    att.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    att.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    VkRenderingInfo ri = {VK_STRUCTURE_TYPE_RENDERING_INFO, NULL, 0, {{0, 0}, {64, 64}}, 1, 0, 1, &att};
    DF(dev, vkCmdBeginRendering)(cb, &ri);
    DF(dev, vkCmdBindPipeline)(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
    DF(dev, vkCmdBindDescriptorSets)(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pl, 0, 1, &set, 0, NULL);
    // AuxData: gl_Position.xy = (pos * scale + offset) / 8192 - 1; pos.xy in {-1, 1} -> scale = offset = 8192.
    float pc[32] = {0};
    pc[0] = 8192.0f; pc[1] = 8192.0f; pc[2] = 8192.0f; pc[3] = 8192.0f;
    DF(dev, vkCmdPushConstants)(cb, pl, VK_SHADER_STAGE_ALL_GRAPHICS, 0, 128, pc);
    DF(dev, vkCmdDraw)(cb, 3, 1, 0, 0);
    DF(dev, vkCmdEndRendering)(cb);
    ib.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT; ib.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
    ib.oldLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL; ib.newLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
    DF(dev, vkCmdPipelineBarrier)(cb, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL, 0, NULL, 1, &ib);
    VkBufferImageCopy c = {0, 0, 0, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {0, 0, 0}, {64, 64, 1}};
    DF(dev, vkCmdCopyImageToBuffer)(cb, img, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buf, 1, &c);
    CHECK(DF(dev, vkEndCommandBuffer)(cb));
    VkQueue q;
    DF(dev, vkGetDeviceQueue)(dev, 0, 0, &q);
    VkSubmitInfo si = {VK_STRUCTURE_TYPE_SUBMIT_INFO, NULL, 0, NULL, NULL, 1, &cb};
    CHECK(DF(dev, vkQueueSubmit)(q, 1, &si, VK_NULL_HANDLE));
    CHECK(DF(dev, vkQueueWaitIdle)(q));
    int lit = 0;
    for (int i = 0; i < 64 * 64; ++i) lit += map[4 * i] == 255;
    printf("rect (%s): %d of 4096 pixels drawn; corners %02x %02x %02x %02x\n", tri ? "triangle list, no tessellation" : "patch list",
           lit, map[0], map[4 * 63], map[4 * 63 * 64], map[4 * 4095]);
    return 0;
}
