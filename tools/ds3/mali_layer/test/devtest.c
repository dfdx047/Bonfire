// SPDX-License-Identifier: GPL-3.0-or-later
// Bonfire: device test for VkLayer_bonfire_mali. Creates the device the way the DS3 renderer does
// (vk_instance.cpp: push descriptor, vertex attribute divisor, robustness2 + nullDescriptor) and runs a compute
// shader through a pushed set holding null image views. usage: devtest <libVkLayer_bonfire_mali.so | system>
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>
#include <vulkan/vulkan.h>

static const uint32_t spv[] = {
#include "devtest.spv.inc"
};
static const uint32_t spv_bc[] = {
#include "devtest_bc.spv.inc"
};
static PFN_vkGetInstanceProcAddr gipa;
static PFN_vkGetDeviceProcAddr gdpa;
#define IF(i, n) ((PFN_##n)gipa(i, #n))
#define DF(d, n) ((PFN_##n)gdpa(d, #n))
#define CHECK(x) do { VkResult r_ = (x); if (r_ != VK_SUCCESS) { printf("FAIL %s = %d\n", #x, r_); return 1; } } while (0)

int main(int argc, char** argv) {
    const char* lib = argc > 1 ? argv[1] : "system";
    void* h = dlopen(strcmp(lib, "system") == 0 ? "libvulkan.so" : lib, RTLD_NOW | RTLD_LOCAL);
    if (!h) { printf("dlopen: %s\n", dlerror()); return 1; }
    gipa = (PFN_vkGetInstanceProcAddr)dlsym(h, "vkGetInstanceProcAddr");
    VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO, NULL, "devtest", 1, "bonfire", 1, VK_API_VERSION_1_3};
    VkInstanceCreateInfo ici = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, NULL, 0, &app};
    VkInstance inst;
    CHECK(((PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance"))(&ici, NULL, &inst));
    uint32_t n = 1;
    VkPhysicalDevice pd;
    IF(inst, vkEnumeratePhysicalDevices)(inst, &n, &pd);
    gdpa = IF(inst, vkGetDeviceProcAddr);

    uint32_t ne = 0;
    IF(inst, vkEnumerateDeviceExtensionProperties)(pd, NULL, &ne, NULL);
    VkExtensionProperties ext[512];
    if (ne > 512) ne = 512;
    IF(inst, vkEnumerateDeviceExtensionProperties)(pd, NULL, &ne, ext);
    const char* want[] = {"VK_ANDROID_external_memory_android_hardware_buffer", "VK_EXT_queue_family_foreign",
                          "VK_KHR_external_semaphore_fd", "VK_KHR_push_descriptor", "VK_EXT_vertex_attribute_divisor",
                          "VK_EXT_robustness2"};
    for (int i = 0; i < 6; ++i) {
        int found = 0;
        for (uint32_t k = 0; k < ne; ++k) found |= strcmp(ext[k].extensionName, want[i]) == 0;
        printf("extension %-52s %s\n", want[i], found ? "yes" : "NO");
        if (!found) { printf("RESULT: the renderer would abort here (missing %s)\n", want[i]); return 2; }
    }
    VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT divf = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT};
    VkPhysicalDeviceRobustness2FeaturesEXT r2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_EXT, &divf};
    VkPhysicalDeviceVulkan13Features v13 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES, &r2};
    VkPhysicalDeviceFeatures2 f2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &v13};
    IF(inst, vkGetPhysicalDeviceFeatures2)(pd, &f2);
    VkPhysicalDevicePushDescriptorPropertiesKHR pushp = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PUSH_DESCRIPTOR_PROPERTIES_KHR};
    VkPhysicalDeviceDriverProperties drv = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES, &pushp};
    VkPhysicalDeviceProperties2 p2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &drv};
    IF(inst, vkGetPhysicalDeviceProperties2)(pd, &p2);
    printf("device %s driverID %u | robustBufferAccess2 %u robustImageAccess2 %u nullDescriptor %u | divisor %u | maxPushDescriptors %u\n",
           p2.properties.deviceName, drv.driverID, r2.robustBufferAccess2, r2.robustImageAccess2, r2.nullDescriptor,
           divf.vertexAttributeInstanceRateDivisor, pushp.maxPushDescriptors);

    // As vk_instance.cpp: robustness2 (nullDescriptor), divisor features, dynamic rendering, sync2.
    VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT divOn = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT, NULL, VK_TRUE};
    VkPhysicalDeviceRobustness2FeaturesEXT r2On = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_EXT, &divOn,
                                                   r2.robustBufferAccess2, r2.robustImageAccess2, VK_TRUE};
    VkPhysicalDeviceVulkan13Features v13On = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES, &r2On};
    v13On.dynamicRendering = VK_TRUE; v13On.synchronization2 = VK_TRUE; v13On.robustImageAccess = v13.robustImageAccess;
    VkPhysicalDeviceFeatures2 fOn = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &v13On};
    fOn.features.robustBufferAccess = f2.features.robustBufferAccess;
    fOn.features.imageCubeArray = f2.features.imageCubeArray;
    float prio = 1.0f;
    VkDeviceQueueCreateInfo qci = {VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, NULL, 0, 0, 1, &prio};
    VkDeviceCreateInfo dci = {VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, &fOn, 0, 1, &qci, 0, NULL, 6, want, NULL};
    VkDevice dev;
    CHECK(IF(inst, vkCreateDevice)(pd, &dci, NULL, &dev));
    printf("vkCreateDevice OK\n");

    // Pushed set: 0 UBO, 1 combined sampler (null view), 2 SSBO, 3 storage image (null view), 4 cube (unwritten).
    VkDescriptorSetLayoutBinding b[5] = {
        {0, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT},
        {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT},
        {2, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT},
        {3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT},
        {4, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT}};
    VkDescriptorSetLayoutCreateInfo dslci = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL,
                                             VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR, 5, b};
    VkDescriptorSetLayout dsl;
    CHECK(DF(dev, vkCreateDescriptorSetLayout)(dev, &dslci, NULL, &dsl));
    VkPipelineLayoutCreateInfo plci = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &dsl};
    VkPipelineLayout pl;
    CHECK(DF(dev, vkCreatePipelineLayout)(dev, &plci, NULL, &pl));
    VkShaderModuleCreateInfo smci = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, sizeof(spv), spv};
    VkShaderModule sm;
    CHECK(DF(dev, vkCreateShaderModule)(dev, &smci, NULL, &sm));
    VkComputePipelineCreateInfo cpci = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, NULL, 0,
        {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_COMPUTE_BIT, sm, "main"}, pl};
    VkPipeline pipe;
    CHECK(DF(dev, vkCreateComputePipelines)(dev, VK_NULL_HANDLE, 1, &cpci, NULL, &pipe));

    // Host-visible buffer: [0..15] UBO (a = 7), [256..271] SSBO.
    VkBufferCreateInfo bci = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, NULL, 0, 512,
                              VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT};
    VkBuffer buf;
    CHECK(DF(dev, vkCreateBuffer)(dev, &bci, NULL, &buf));
    VkMemoryRequirements req;
    DF(dev, vkGetBufferMemoryRequirements)(dev, buf, &req);
    VkPhysicalDeviceMemoryProperties mp;
    IF(inst, vkGetPhysicalDeviceMemoryProperties)(pd, &mp);
    uint32_t mt = 0;
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i)
        if ((req.memoryTypeBits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & 6) == 6) { mt = i; break; }
    VkMemoryAllocateInfo mai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, req.size, mt};
    VkDeviceMemory mem;
    CHECK(DF(dev, vkAllocateMemory)(dev, &mai, NULL, &mem));
    CHECK(DF(dev, vkBindBufferMemory)(dev, buf, mem, 0));
    uint32_t* map;
    CHECK(DF(dev, vkMapMemory)(dev, mem, 0, VK_WHOLE_SIZE, 0, (void**)&map));
    memset(map, 0xee, 512);
    map[0] = 7;
    VkSamplerCreateInfo sci = {VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    VkSampler samp;
    CHECK(DF(dev, vkCreateSampler)(dev, &sci, NULL, &samp));

    VkCommandPoolCreateInfo cpi = {VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, NULL, VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, 0};
    VkCommandPool cp;
    CHECK(DF(dev, vkCreateCommandPool)(dev, &cpi, NULL, &cp));
    VkCommandBufferAllocateInfo cbai = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, NULL, cp, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
    VkCommandBuffer cb;
    CHECK(DF(dev, vkAllocateCommandBuffers)(dev, &cbai, &cb));
    VkQueue q;
    DF(dev, vkGetDeviceQueue)(dev, 0, 0, &q);
    PFN_vkCmdPushDescriptorSetKHR push = DF(dev, vkCmdPushDescriptorSetKHR);
    if (!push) { printf("FAIL: no vkCmdPushDescriptorSetKHR\n"); return 1; }
    for (int round = 0; round < 3; ++round) { // 3 rounds: the per-command-buffer pool is recycled on begin
        VkCommandBufferBeginInfo bi = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        CHECK(DF(dev, vkBeginCommandBuffer)(cb, &bi));
        DF(dev, vkCmdBindPipeline)(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
        VkDescriptorBufferInfo ubo = {buf, 0, 16}, ssbo = {buf, 256, 16};
        VkDescriptorImageInfo nullTex = {samp, VK_NULL_HANDLE, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkDescriptorImageInfo nullImg = {VK_NULL_HANDLE, VK_NULL_HANDLE, VK_IMAGE_LAYOUT_GENERAL};
        VkWriteDescriptorSet w[4] = {
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 0, 0, 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, NULL, &ubo},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 1, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &nullTex},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 2, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, NULL, &ssbo},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 3, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, &nullImg}};
        for (int k = 0; k < 600; ++k) push(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 4, w); // > one pool of 512 sets
        DF(dev, vkCmdDispatch)(cb, 1, 1, 1);
        CHECK(DF(dev, vkEndCommandBuffer)(cb));
        VkSubmitInfo si = {VK_STRUCTURE_TYPE_SUBMIT_INFO, NULL, 0, NULL, NULL, 1, &cb};
        CHECK(DF(dev, vkQueueSubmit)(q, 1, &si, VK_NULL_HANDLE));
        CHECK(DF(dev, vkQueueWaitIdle)(q));
        printf("round %d: out = %u %u %u %u (expect 7 0 0 12345)\n", round, map[64], map[65], map[66], map[67]);
        map[64] = map[65] = map[66] = map[67] = 0xeeeeeeee;
    }

    // ---- BC: BC1 8x8 (2 mips) and BC4 4x4 uploaded with vkCmdCopyBufferToImage, read back by a compute shader
    // bound BEFORE the copies (the layer's decode must put the compute pipeline and set back).
    {
        VkPhysicalDeviceFeatures pf;
        IF(inst, vkGetPhysicalDeviceFeatures)(pd, &pf);
        VkFormatProperties fp;
        IF(inst, vkGetPhysicalDeviceFormatProperties)(pd, VK_FORMAT_BC1_RGBA_UNORM_BLOCK, &fp);
        printf("BC: textureCompressionBC %u, BC1 optimal features 0x%x\n", pf.textureCompressionBC, fp.optimalTilingFeatures);
        VkDescriptorSetLayoutBinding bb[3] = {
            {0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT},
            {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT},
            {2, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT}};
        VkDescriptorSetLayoutCreateInfo bdci = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL,
                                                VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR, 3, bb};
        VkDescriptorSetLayout bdsl;
        CHECK(DF(dev, vkCreateDescriptorSetLayout)(dev, &bdci, NULL, &bdsl));
        VkPipelineLayoutCreateInfo bplci = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &bdsl};
        VkPipelineLayout bpl;
        CHECK(DF(dev, vkCreatePipelineLayout)(dev, &bplci, NULL, &bpl));
        VkShaderModuleCreateInfo bsm = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, sizeof(spv_bc), spv_bc};
        VkShaderModule bmod;
        CHECK(DF(dev, vkCreateShaderModule)(dev, &bsm, NULL, &bmod));
        VkComputePipelineCreateInfo bcp = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, NULL, 0,
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_COMPUTE_BIT, bmod, "main"}, bpl};
        VkPipeline bpipe;
        CHECK(DF(dev, vkCreateComputePipelines)(dev, VK_NULL_HANDLE, 1, &bcp, NULL, &bpipe));
        VkImage img[2];
        VkDeviceMemory imem[2];
        VkImageView iv[2];
        VkFormat fmts[2] = {VK_FORMAT_BC1_RGBA_UNORM_BLOCK, VK_FORMAT_BC4_UNORM_BLOCK};
        uint32_t sizes[2] = {8, 4}, mips[2] = {2, 1};
        for (int i = 0; i < 2; ++i) {
            VkImageCreateInfo ic = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, NULL,
                VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT | VK_IMAGE_CREATE_EXTENDED_USAGE_BIT, VK_IMAGE_TYPE_2D, fmts[i],
                {sizes[i], sizes[i], 1}, mips[i], 1, VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_TILING_OPTIMAL,
                VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_STORAGE_BIT};
            CHECK(DF(dev, vkCreateImage)(dev, &ic, NULL, &img[i]));
            VkMemoryRequirements r;
            DF(dev, vkGetImageMemoryRequirements)(dev, img[i], &r);
            uint32_t t = 0;
            for (uint32_t k = 0; k < mp.memoryTypeCount; ++k) if (r.memoryTypeBits & (1u << k)) { t = k; break; }
            VkMemoryAllocateInfo a = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, r.size, t};
            CHECK(DF(dev, vkAllocateMemory)(dev, &a, NULL, &imem[i]));
            CHECK(DF(dev, vkBindImageMemory)(dev, img[i], imem[i], 0));
            VkImageViewCreateInfo vc = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, NULL, 0, img[i], VK_IMAGE_VIEW_TYPE_2D,
                fmts[i], {0}, {VK_IMAGE_ASPECT_COLOR_BIT, 0, mips[i], 0, 1}};
            CHECK(DF(dev, vkCreateImageView)(dev, &vc, NULL, &iv[i]));
        }
        // Source blocks at offset 0 (BC1 mip0: 4 blocks), 32 (BC1 mip1: 1 block), 72 (BC4, not 64-aligned).
        uint32_t* src = map + 32; // byte 128 of the shared buffer
        memset(src, 0, 128);
        const uint32_t red = 0xF800u | (0xF800u << 16), blue = 0x001Fu | (0x001Fu << 16);
        src[0] = red;  src[1] = 0;   // block (0,0) red
        src[2] = red;  src[3] = 0;   // block (1,0)
        src[4] = red;  src[5] = 0;   // block (0,1)
        src[6] = blue; src[7] = 0;   // block (1,1) blue
        src[8] = red;  src[9] = 0;   // mip 1
        src[18] = 200u | (0u << 8); src[19] = 0; // BC4 at byte 72 of the source area: ep0 200, ep1 0, indices 0
        VkCommandBufferBeginInfo bi = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        CHECK(DF(dev, vkBeginCommandBuffer)(cb, &bi));
        DF(dev, vkCmdBindPipeline)(cb, VK_PIPELINE_BIND_POINT_COMPUTE, bpipe);
        VkDescriptorImageInfo t0 = {samp, iv[0], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkDescriptorImageInfo t1 = {samp, iv[1], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkDescriptorBufferInfo ob = {buf, 256, 32};
        VkWriteDescriptorSet bw[3] = {
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 0, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &t0},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 1, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &t1},
            {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, 0, 2, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, NULL, &ob}};
        push(cb, VK_PIPELINE_BIND_POINT_COMPUTE, bpl, 0, 3, bw);
        VkImageMemoryBarrier ib[2];
        for (int i = 0; i < 2; ++i) {
            VkImageMemoryBarrier b = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, NULL, 0, VK_ACCESS_TRANSFER_WRITE_BIT,
                VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED,
                img[i], {VK_IMAGE_ASPECT_COLOR_BIT, 0, mips[i], 0, 1}};
            ib[i] = b;
        }
        DF(dev, vkCmdPipelineBarrier)(cb, VK_PIPELINE_STAGE_HOST_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL, 0, NULL, 2, ib);
        VkBufferImageCopy c1[2] = {{128, 0, 0, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {0, 0, 0}, {8, 8, 1}},
                                   {128 + 32, 0, 0, {VK_IMAGE_ASPECT_COLOR_BIT, 1, 0, 1}, {0, 0, 0}, {4, 4, 1}}};
        DF(dev, vkCmdCopyBufferToImage)(cb, buf, img[0], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 2, c1);
        VkBufferImageCopy c4 = {128 + 72, 0, 0, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {0, 0, 0}, {4, 4, 1}};
        DF(dev, vkCmdCopyBufferToImage)(cb, buf, img[1], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &c4);
        for (int i = 0; i < 2; ++i) {
            ib[i].srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT; ib[i].dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
            ib[i].oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL; ib[i].newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        }
        DF(dev, vkCmdPipelineBarrier)(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 0, NULL, 0, NULL, 2, ib);
        DF(dev, vkCmdDispatch)(cb, 1, 1, 1); // no rebind: relies on the state the layer restores
        CHECK(DF(dev, vkEndCommandBuffer)(cb));
        VkSubmitInfo si = {VK_STRUCTURE_TYPE_SUBMIT_INFO, NULL, 0, NULL, NULL, 1, &cb};
        CHECK(DF(dev, vkQueueSubmit)(q, 1, &si, VK_NULL_HANDLE));
        CHECK(DF(dev, vkQueueWaitIdle)(q));
        printf("BC: red block %u %u %u, blue block b=%u, BC4 %u, BC1 mip1 r=%u, marker %u (expect 255 0 0, 255, 200, 255, 4242)\n",
               map[64], map[65], map[66], map[67], map[68], map[69], map[70]);
        int ok = map[64] == 255 && map[65] == 0 && map[66] == 0 && map[67] == 255 && map[68] == 200 && map[69] == 255 && map[70] == 4242;
        printf("BC: %s\n", ok ? "OK" : "FAIL");
        for (int i = 0; i < 2; ++i) {
            DF(dev, vkDestroyImageView)(dev, iv[i], NULL);
            DF(dev, vkDestroyImage)(dev, img[i], NULL);
            DF(dev, vkFreeMemory)(dev, imem[i], NULL);
        }
        DF(dev, vkDestroyPipeline)(dev, bpipe, NULL);
        DF(dev, vkDestroyShaderModule)(dev, bmod, NULL);
        DF(dev, vkDestroyPipelineLayout)(dev, bpl, NULL);
        DF(dev, vkDestroyDescriptorSetLayout)(dev, bdsl, NULL);
        if (!ok) return 3;
    }
    DF(dev, vkDestroyCommandPool)(dev, cp, NULL);
    DF(dev, vkDestroyPipeline)(dev, pipe, NULL);
    DF(dev, vkDestroyShaderModule)(dev, sm, NULL);
    DF(dev, vkDestroyPipelineLayout)(dev, pl, NULL);
    DF(dev, vkDestroyDescriptorSetLayout)(dev, dsl, NULL);
    DF(dev, vkDestroySampler)(dev, samp, NULL);
    DF(dev, vkDestroyBuffer)(dev, buf, NULL);
    DF(dev, vkFreeMemory)(dev, mem, NULL);
    DF(dev, vkDestroyDevice)(dev, NULL);
    IF(inst, vkDestroyInstance)(inst, NULL);
    printf("RESULT: OK\n");
    return 0;
}
