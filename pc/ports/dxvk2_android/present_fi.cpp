// Geracao de quadros (Frame Interpolation, DXVK_FI=1) para DXVK 2.7.1 Native Android (Vulkan 1.3).
#include "present_fi.h"

#include <algorithm>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#ifdef __ANDROID__
#include <android/log.h>
extern "C" __attribute__((weak)) int nfsRuntimeLog(int, const char*, const char*, ...);
#endif

#include "fx/generated/dxvk_fi_p1.h"
#include "fx/generated/dxvk_fi_p2.h"
#include "fx/generated/dxvk_fi_p3.h"
#include "fx/generated/dxvk_fi_p4.h"

namespace dxvk {

  namespace {
    void fiLog(const char* fmt, ...) {
      char buf[512];
      va_list ap;
      va_start(ap, fmt);
      std::vsnprintf(buf, sizeof(buf), fmt, ap);
      va_end(ap);
#ifdef __ANDROID__
      (nfsRuntimeLog ? nfsRuntimeLog : __android_log_print)(ANDROID_LOG_INFO, "MGR", "present-fi %s", buf);
#else
      std::fprintf(stderr, "present-fi %s\n", buf);
#endif
    }

    uint32_t divUp(uint32_t a, uint32_t b) { return (a + b - 1u) / b; }

    int readEnvInt(const char* name, int def) {
      const char* v = std::getenv(name);
      return (v && *v) ? std::atoi(v) : def;
    }
  }


  bool DxvkPresentFi::enabled() {
    static const bool on = readEnvInt("DXVK_FI", 0) != 0;
    return on;
  }


  int DxvkPresentFi::quality() {
    static const int q = std::clamp(readEnvInt("DXVK_FI_QUALITY", 1), 0, 2);
    return q;
  }


  DxvkPresentFi::DxvkPresentFi(const Rc<DxvkDevice>& device)
  : m_device(device), m_enabled(enabled()), m_quality(quality()) {
    m_statsStart = std::chrono::steady_clock::now();
    if (m_enabled) {
      if (!initPipelines()) {
        m_broken = true;
        fiLog("(DXVK 2.7.1) falha ao criar pipelines compute de FI; desativado");
      } else {
        fiLog("(DXVK 2.7.1) ativado: quality=%d (FIFO forcado, +1 quadro gerado por quadro real)", m_quality);
      }
    }
  }


  DxvkPresentFi::~DxvkPresentFi() {
    auto vkd = m_device->vkd();
    VkDevice dev = vkd->device();
    for (auto p : m_pipelines)
      if (p) vkd->vkDestroyPipeline(dev, p, nullptr);
    if (m_pipeLayout) vkd->vkDestroyPipelineLayout(dev, m_pipeLayout, nullptr);
    if (m_descPool)   vkd->vkDestroyDescriptorPool(dev, m_descPool, nullptr);
    if (m_setLayout)  vkd->vkDestroyDescriptorSetLayout(dev, m_setLayout, nullptr);
    if (m_sampler)    vkd->vkDestroySampler(dev, m_sampler, nullptr);
  }


  bool DxvkPresentFi::initPipelines() {
    auto vkd = m_device->vkd();
    VkDevice dev = vkd->device();

    // 14 bindings conforme fx/dxvk_fi.glsl
    const std::array<VkDescriptorSetLayoutBinding, 14> bindings = {{
      {  0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_cur
      {  1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_prev
      {  2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_hist_out
      {  3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_gen
      {  4, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_q_prev
      {  5, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_q_cur
      {  6, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_q_out
      {  7, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_s_prev
      {  8, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_s_cur
      {  9, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_s_out
      { 10, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_vs
      { 11, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_v8_out
      { 12, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // u_v8
      { 13, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,         1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr }, // counters
    }};

    VkDescriptorSetLayoutCreateInfo dslInfo = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO };
    dslInfo.bindingCount = uint32_t(bindings.size());
    dslInfo.pBindings    = bindings.data();
    if (vkd->vkCreateDescriptorSetLayout(dev, &dslInfo, nullptr, &m_setLayout) != VK_SUCCESS)
      return false;

    VkPushConstantRange pcRange = { VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(FiPush) };
    VkPipelineLayoutCreateInfo plInfo = { VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO };
    plInfo.setLayoutCount         = 1;
    plInfo.pSetLayouts            = &m_setLayout;
    plInfo.pushConstantRangeCount = 1;
    plInfo.pPushConstantRanges    = &pcRange;
    if (vkd->vkCreatePipelineLayout(dev, &plInfo, nullptr, &m_pipeLayout) != VK_SUCCESS)
      return false;

    const std::array<VkDescriptorPoolSize, 3> poolSizes = {{
      { VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 7 * kSlots },
      { VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          6 * kSlots },
      { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,         1 * kSlots },
    }};
    VkDescriptorPoolCreateInfo dpInfo = { VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO };
    dpInfo.maxSets       = kSlots;
    dpInfo.poolSizeCount = uint32_t(poolSizes.size());
    dpInfo.pPoolSizes    = poolSizes.data();
    if (vkd->vkCreateDescriptorPool(dev, &dpInfo, nullptr, &m_descPool) != VK_SUCCESS)
      return false;

    std::array<VkDescriptorSetLayout, kSlots> layouts;
    layouts.fill(m_setLayout);
    VkDescriptorSetAllocateInfo dsAlloc = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO };
    dsAlloc.descriptorPool     = m_descPool;
    dsAlloc.descriptorSetCount = kSlots;
    dsAlloc.pSetLayouts        = layouts.data();
    if (vkd->vkAllocateDescriptorSets(dev, &dsAlloc, m_sets.data()) != VK_SUCCESS)
      return false;

    VkSamplerCreateInfo sampInfo = { VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO };
    sampInfo.magFilter     = VK_FILTER_LINEAR;
    sampInfo.minFilter     = VK_FILTER_LINEAR;
    sampInfo.mipmapMode    = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    sampInfo.addressModeU  = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sampInfo.addressModeV  = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sampInfo.addressModeW  = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sampInfo.maxAnisotropy = 1.0f;
    if (vkd->vkCreateSampler(dev, &sampInfo, nullptr, &m_sampler) != VK_SUCCESS)
      return false;

    const uint32_t* codes[4] = { dxvk_fi_p1, dxvk_fi_p2, dxvk_fi_p3, dxvk_fi_p4 };
    const size_t    sizes[4] = { sizeof(dxvk_fi_p1), sizeof(dxvk_fi_p2), sizeof(dxvk_fi_p3), sizeof(dxvk_fi_p4) };
    for (uint32_t i = 0; i < 4; ++i) {
      VkShaderModuleCreateInfo smInfo = { VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO };
      smInfo.codeSize = sizes[i];
      smInfo.pCode    = codes[i];
      VkShaderModule mod = VK_NULL_HANDLE;
      if (vkd->vkCreateShaderModule(dev, &smInfo, nullptr, &mod) != VK_SUCCESS)
        return false;

      VkComputePipelineCreateInfo cpInfo = { VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO };
      cpInfo.stage.sType  = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
      cpInfo.stage.stage  = VK_SHADER_STAGE_COMPUTE_BIT;
      cpInfo.stage.module = mod;
      cpInfo.stage.pName  = "main";
      cpInfo.layout       = m_pipeLayout;

      VkResult st = vkd->vkCreateComputePipelines(dev, VK_NULL_HANDLE, 1, &cpInfo, nullptr, &m_pipelines[i]);
      vkd->vkDestroyShaderModule(dev, mod, nullptr);
      if (st != VK_SUCCESS)
        return false;
    }
    return true;
  }


  DxvkPresentFi::FiImage DxvkPresentFi::createFiImage(VkExtent2D size, VkFormat format) {
    DxvkImageCreateInfo info = { };
    info.type          = VK_IMAGE_TYPE_2D;
    info.format        = format;
    info.flags         = 0;
    info.sampleCount   = VK_SAMPLE_COUNT_1_BIT;
    info.extent        = { size.width, size.height, 1u };
    info.numLayers     = 1u;
    info.mipLevels     = 1u;
    info.usage         = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    info.stages        = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
    info.access        = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT;
    info.tiling        = VK_IMAGE_TILING_OPTIMAL;
    info.layout        = VK_IMAGE_LAYOUT_GENERAL;
    info.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    FiImage out;
    out.image = m_device->createImage(info, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);

    DxvkImageViewKey vk = { };
    vk.viewType   = VK_IMAGE_VIEW_TYPE_2D;
    vk.format     = format;
    vk.aspects    = VK_IMAGE_ASPECT_COLOR_BIT;
    vk.mipIndex   = 0u;
    vk.mipCount   = 1u;
    vk.layerIndex = 0u;
    vk.layerCount = 1u;
    vk.usage      = VK_IMAGE_USAGE_SAMPLED_BIT;
    out.sampled   = out.image->createView(vk);
    vk.usage      = VK_IMAGE_USAGE_STORAGE_BIT;
    out.storage   = out.image->createView(vk);
    return out;
  }


  bool DxvkPresentFi::ensureResources(VkExtent2D size) {
    if (m_broken)
      return false;
    if (m_size.width == size.width && m_size.height == size.height && m_gen.image != nullptr)
      return true;
    try {
      m_size  = size;
      m_k     = int32_t(std::max<uint32_t>(1u, (size.width + 640u) / 1280u));
      uint32_t d = 4u * uint32_t(m_k);
      m_qSize = { divUp(size.width, d),      divUp(size.height, d) };
      m_sSize = { divUp(m_qSize.width, 4u),  divUp(m_qSize.height, 4u) };
      m_bSize = { divUp(m_qSize.width, 2u),  divUp(m_qSize.height, 2u) };
      for (int i = 0; i < 2; ++i) {
        m_hist[i] = createFiImage(size,    VK_FORMAT_R8G8B8A8_UNORM);
        m_q[i]    = createFiImage(m_qSize, VK_FORMAT_R8G8B8A8_UNORM);
        m_s[i]    = createFiImage(m_sSize, VK_FORMAT_R8G8B8A8_UNORM);
      }
      m_vs8 = createFiImage(m_sSize, VK_FORMAT_R16G16B16A16_SFLOAT);
      m_v8  = createFiImage(m_bSize, VK_FORMAT_R16G16B16A16_SFLOAT);
      m_gen = createFiImage(size,    VK_FORMAT_R8G8B8A8_UNORM);

      if (m_counters == nullptr) {
        DxvkBufferCreateInfo binfo = { };
        binfo.size   = 256u * kSlots;
        binfo.usage  = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
        binfo.stages = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
        binfo.access = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT;
        m_counters   = m_device->createBuffer(binfo, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        std::memset(m_counters->mapPtr(0), 0, binfo.size);
      }
      m_historyValid = false;
      m_parity = 0;
      fiLog("recursos alocados: %ux%u (k=%d, q=%ux%u, s=%ux%u, b=%ux%u)",
        size.width, size.height, m_k, m_qSize.width, m_qSize.height, m_sSize.width, m_sSize.height, m_bSize.width, m_bSize.height);
      return true;
    } catch (...) {
      m_broken = true;
      return false;
    }
  }


  void DxvkPresentFi::transitionToGeneral(const Rc<DxvkCommandList>& cmd, FiImage& img) {
    if (img.initialized)
      return;
    img.initialized = true;
    VkImageMemoryBarrier2 bar = { VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2 };
    bar.srcStageMask     = VK_PIPELINE_STAGE_2_TOP_OF_PIPE_BIT;
    bar.srcAccessMask    = 0;
    bar.dstStageMask     = VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
    bar.dstAccessMask    = VK_ACCESS_2_SHADER_READ_BIT | VK_ACCESS_2_SHADER_WRITE_BIT;
    bar.oldLayout        = VK_IMAGE_LAYOUT_UNDEFINED;
    bar.newLayout        = VK_IMAGE_LAYOUT_GENERAL;
    bar.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    bar.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    bar.image            = img.image->handle();
    bar.subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };

    VkDependencyInfo dep = { VK_STRUCTURE_TYPE_DEPENDENCY_INFO };
    dep.imageMemoryBarrierCount = 1;
    dep.pImageMemoryBarriers    = &bar;
    cmd->cmdPipelineBarrier(DxvkCmdBuffer::ExecBuffer, &dep);
  }


  void DxvkPresentFi::computeBarrier(const Rc<DxvkCommandList>& cmd) {
    VkMemoryBarrier2 bar = { VK_STRUCTURE_TYPE_MEMORY_BARRIER_2 };
    bar.srcStageMask  = VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;
    bar.srcAccessMask = VK_ACCESS_2_SHADER_WRITE_BIT;
    bar.dstStageMask  = VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
    bar.dstAccessMask = VK_ACCESS_2_SHADER_READ_BIT | VK_ACCESS_2_SHADER_WRITE_BIT;

    VkDependencyInfo dep = { VK_STRUCTURE_TYPE_DEPENDENCY_INFO };
    dep.memoryBarrierCount = 1;
    dep.pMemoryBarriers    = &bar;
    cmd->cmdPipelineBarrier(DxvkCmdBuffer::ExecBuffer, &dep);
  }


  bool DxvkPresentFi::beginFrame(const Rc<DxvkImageView>& backBuffer) {
    if (!m_enabled || m_broken)
      return false;
    auto now = std::chrono::steady_clock::now();
    auto gap = now - m_lastFrame;
    m_lastFrame = now;

    const auto& info = backBuffer->image()->info();
    if (info.sampleCount != VK_SAMPLE_COUNT_1_BIT || !ensureResources({ info.extent.width, info.extent.height })) {
      m_historyValid = false;
      return false;
    }
    if (gap > std::chrono::milliseconds(150))
      m_historyValid = false;
    return m_historyValid;
  }


  Rc<DxvkImageView> DxvkPresentFi::record(
    const Rc<DxvkCommandList>& cmd,
    const Rc<DxvkImageView>&   curView,
          bool                 generate) {
    if (!m_enabled || m_broken || m_gen.image == nullptr)
      return nullptr;

    // Garantir que todas as imagens internas estejam em VK_IMAGE_LAYOUT_GENERAL
    for (int i = 0; i < 2; ++i) {
      transitionToGeneral(cmd, m_hist[i]);
      transitionToGeneral(cmd, m_q[i]);
      transitionToGeneral(cmd, m_s[i]);
    }
    transitionToGeneral(cmd, m_vs8);
    transitionToGeneral(cmd, m_v8);
    transitionToGeneral(cmd, m_gen);

    // Garantir visibilidade da escrita de renderizacao do backbuffer antes do compute ler curView
    VkMemoryBarrier2 preBar = { VK_STRUCTURE_TYPE_MEMORY_BARRIER_2 };
    preBar.srcStageMask  = VK_PIPELINE_STAGE_2_ALL_GRAPHICS_BIT | VK_PIPELINE_STAGE_2_TRANSFER_BIT;
    preBar.srcAccessMask = VK_ACCESS_2_MEMORY_WRITE_BIT;
    preBar.dstStageMask  = VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;
    preBar.dstAccessMask = VK_ACCESS_2_SHADER_READ_BIT;
    VkDependencyInfo preDep = { VK_STRUCTURE_TYPE_DEPENDENCY_INFO };
    preDep.memoryBarrierCount = 1;
    preDep.pMemoryBarriers    = &preBar;
    cmd->cmdPipelineBarrier(DxvkCmdBuffer::ExecBuffer, &preDep);

    const uint32_t prev = m_parity;
    const uint32_t next = 1u - m_parity;
    const uint32_t slot = uint32_t(m_frame % kSlots);
    VkDescriptorSet dset = m_sets[slot];

    // Ler contadores de 8 quadros atras (ja concluidos na GPU) e zerar slot atual
    uint32_t* ctr = reinterpret_cast<uint32_t*>(m_counters->mapPtr(256u * slot));
    if (m_frame >= kSlots && ctr[0] > 0 && ctr[2] == ctr[0])
      m_statCuts++;
    std::memset(ctr, 0, 16);

    VkImageLayout curLayout = curView->image()->info().layout;
    VkDescriptorImageInfo imgs[13] = {
      { m_sampler,      curView->handle(),            curLayout },
      { m_sampler,      m_hist[prev].sampled->handle(), VK_IMAGE_LAYOUT_GENERAL },
      { VK_NULL_HANDLE, m_hist[next].storage->handle(), VK_IMAGE_LAYOUT_GENERAL },
      { VK_NULL_HANDLE, m_gen.storage->handle(),        VK_IMAGE_LAYOUT_GENERAL },
      { m_sampler,      m_q[prev].sampled->handle(),    VK_IMAGE_LAYOUT_GENERAL },
      { m_sampler,      m_q[next].sampled->handle(),    VK_IMAGE_LAYOUT_GENERAL },
      { VK_NULL_HANDLE, m_q[next].storage->handle(),    VK_IMAGE_LAYOUT_GENERAL },
      { m_sampler,      m_s[prev].sampled->handle(),    VK_IMAGE_LAYOUT_GENERAL },
      { m_sampler,      m_s[next].sampled->handle(),    VK_IMAGE_LAYOUT_GENERAL },
      { VK_NULL_HANDLE, m_s[next].storage->handle(),    VK_IMAGE_LAYOUT_GENERAL },
      { VK_NULL_HANDLE, m_vs8.storage->handle(),        VK_IMAGE_LAYOUT_GENERAL },
      { VK_NULL_HANDLE, m_v8.storage->handle(),         VK_IMAGE_LAYOUT_GENERAL },
      { m_sampler,      m_v8.sampled->handle(),         VK_IMAGE_LAYOUT_GENERAL },
    };
    auto bufSlice = m_counters->getSliceInfo(256u * slot, 16u);
    VkDescriptorBufferInfo bufInfo = { bufSlice.buffer, bufSlice.offset, bufSlice.size };

    const VkDescriptorType types[14] = {
      VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
      VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
      VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
      VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
      VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
      VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,          VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
      VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
    };

    VkWriteDescriptorSet writes[14] = { };
    for (uint32_t i = 0; i < 14; ++i) {
      writes[i].sType           = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
      writes[i].dstSet          = dset;
      writes[i].dstBinding      = i;
      writes[i].descriptorCount = 1;
      writes[i].descriptorType  = types[i];
      if (i < 13) writes[i].pImageInfo  = &imgs[i];
      else        writes[i].pBufferInfo = &bufInfo;
    }
    m_device->vkd()->vkUpdateDescriptorSets(m_device->vkd()->device(), 14, writes, 0, nullptr);

    FiPush push = { };
    push.full_size[0] = int32_t(m_size.width);  push.full_size[1] = int32_t(m_size.height);
    push.q_size[0]    = int32_t(m_qSize.width); push.q_size[1]    = int32_t(m_qSize.height);
    push.s_size[0]    = int32_t(m_sSize.width); push.s_size[1]    = int32_t(m_sSize.height);
    push.b_size[0]    = int32_t(m_bSize.width); push.b_size[1]    = int32_t(m_bSize.height);
    push.k            = m_k;
    push.quality      = m_quality;
    push.mode         = generate ? 0 : 1;

    cmd->cmdBindDescriptorSets(DxvkCmdBuffer::ExecBuffer, VK_PIPELINE_BIND_POINT_COMPUTE,
      m_pipeLayout, 0, 1, &dset);
    cmd->cmdPushConstants(DxvkCmdBuffer::ExecBuffer, m_pipeLayout, VK_SHADER_STAGE_COMPUTE_BIT,
      0, sizeof(push), &push);

    // Passo 1: piramide de luminancia
    cmd->cmdBindPipeline(DxvkCmdBuffer::ExecBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, m_pipelines[0]);
    cmd->cmdDispatch(DxvkCmdBuffer::ExecBuffer, divUp(m_sSize.width, 2u), divUp(m_sSize.height, 2u), 1u);
    computeBarrier(cmd);

    if (generate && m_quality > 0) {
      // Passo 2: busca de movimento grossa
      cmd->cmdBindPipeline(DxvkCmdBuffer::ExecBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, m_pipelines[1]);
      cmd->cmdDispatch(DxvkCmdBuffer::ExecBuffer, divUp(m_sSize.width, 8u), divUp(m_sSize.height, 8u), 1u);
      computeBarrier(cmd);

      // Passo 3: refinamento de vetores
      cmd->cmdBindPipeline(DxvkCmdBuffer::ExecBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, m_pipelines[2]);
      cmd->cmdDispatch(DxvkCmdBuffer::ExecBuffer, divUp(m_bSize.width, 8u), divUp(m_bSize.height, 8u), 1u);
      computeBarrier(cmd);
    }

    // Passo 4: sintese do quadro intermediario + copia de historico
    cmd->cmdBindPipeline(DxvkCmdBuffer::ExecBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, m_pipelines[3]);
    cmd->cmdDispatch(DxvkCmdBuffer::ExecBuffer, divUp(m_size.width, 8u), divUp(m_size.height, 8u), 1u);
    computeBarrier(cmd);

    // Rastrear recursos no command list
    cmd->track(m_gen.image, DxvkAccess::Write);
    cmd->track(m_hist[next].image, DxvkAccess::Write);
    cmd->track(m_counters, DxvkAccess::Write);

    m_parity = next;
    m_historyValid = true;
    return generate ? m_gen.sampled : nullptr;
  }


  void DxvkPresentFi::endFrame(bool generated) {
    if (!m_enabled)
      return;
    m_frame++;
    m_statGameFrames++;
    if (generated) m_statGenerated++;
    if (m_statGameFrames >= 120) {
      auto now = std::chrono::steady_clock::now();
      double secs = std::chrono::duration<double>(now - m_statsStart).count();
      if (secs > 0.01) {
        double realFps = double(m_statGameFrames) / secs;
        double dispFps = double(m_statGameFrames + m_statGenerated) / secs;
        fiLog("(DXVK 2.7.1): %.1f real FPS -> %.1f display FPS (generated=%llu/%llu, cuts=%llu)",
          realFps, dispFps, (unsigned long long)m_statGenerated, (unsigned long long)m_statGameFrames, (unsigned long long)m_statCuts);
      }
      m_statsStart = now;
      m_statGameFrames = 0;
      m_statGenerated  = 0;
      m_statCuts       = 0;
    }
  }

}
