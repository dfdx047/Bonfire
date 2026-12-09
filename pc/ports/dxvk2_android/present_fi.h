#pragma once
// Geracao de quadros (Frame Interpolation, DXVK_FI=1) para DXVK 2.7.1 Native Android (Vulkan 1.3).
// Reutiliza os 4 shaders compute SPIR-V validados em ../dxvk_android/fx/generated/dxvk_fi_p1..p4.h
// (busca de movimento por blocos em piramide de luminancia + deteccao de corte de cena).
// Desligado por padrao (custo zero quando DXVK_FI != 1).
#include "src/dxvk/dxvk_device.h"
#include "src/dxvk/dxvk_cmdlist.h"
#include <array>
#include <atomic>
#include <chrono>

namespace dxvk {

  class DxvkPresentFi : public RcObject {

  public:

    explicit DxvkPresentFi(const Rc<DxvkDevice>& device);
    ~DxvkPresentFi();

    static bool enabled();
    static int  quality();

    // Decide no inicio do Present se um quadro intermediario sera gerado antes do quadro real.
    bool beginFrame(const Rc<DxvkImageView>& backBuffer);

    // Grava os passes de geracao (generate=true) ou apenas atualizacao de historico (generate=false)
    // no command list atual. Retorna a view amostravel do quadro gerado quando generate=true.
    Rc<DxvkImageView> record(
      const Rc<DxvkCommandList>& cmd,
      const Rc<DxvkImageView>&   curView,
            bool                 generate);

    void endFrame(bool generated);

  private:

    static constexpr uint32_t kSlots = 8;

    struct FiImage {
      Rc<DxvkImage>     image;
      Rc<DxvkImageView> sampled;
      Rc<DxvkImageView> storage;
      bool              initialized = false;
    };

    struct FiPush {
      int32_t full_size[2];
      int32_t q_size[2];
      int32_t s_size[2];
      int32_t b_size[2];
      int32_t k;
      int32_t quality;
      int32_t mode;
      int32_t pad;
    };

    Rc<DxvkDevice>        m_device;
    bool                  m_enabled = false;
    int                   m_quality = 1;
    bool                  m_broken  = false;
    std::atomic<bool>     m_historyValid = { false };
    uint32_t              m_parity  = 0;
    VkExtent2D            m_size    = { 0, 0 };
    int32_t               m_k       = 1;
    VkExtent2D            m_qSize   = { 0, 0 };
    VkExtent2D            m_sSize   = { 0, 0 };
    VkExtent2D            m_bSize   = { 0, 0 };

    VkDescriptorSetLayout m_setLayout   = VK_NULL_HANDLE;
    VkPipelineLayout      m_pipeLayout  = VK_NULL_HANDLE;
    VkDescriptorPool      m_descPool    = VK_NULL_HANDLE;
    VkSampler             m_sampler     = VK_NULL_HANDLE;
    std::array<VkPipeline, 4>        m_pipelines = { };
    std::array<VkDescriptorSet, kSlots> m_sets   = { };

    FiImage               m_hist[2], m_q[2], m_s[2], m_vs8, m_v8, m_gen;
    Rc<DxvkBuffer>        m_counters;

    std::chrono::steady_clock::time_point m_lastFrame{};
    std::chrono::steady_clock::time_point m_statsStart{};
    uint64_t              m_frame = 0;
    uint64_t              m_statGameFrames = 0;
    uint64_t              m_statGenerated  = 0;
    uint64_t              m_statCuts       = 0;

    bool initPipelines();
    bool ensureResources(VkExtent2D size);
    FiImage createFiImage(VkExtent2D size, VkFormat format);
    void transitionToGeneral(const Rc<DxvkCommandList>& cmd, FiImage& img);
    void computeBarrier(const Rc<DxvkCommandList>& cmd);

  };

}
