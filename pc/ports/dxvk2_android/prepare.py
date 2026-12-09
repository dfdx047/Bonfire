"""Prepare the pinned zlib-licensed DXVK 2.7.1 (D3D9 only) for Android ARM64.

Copies the sources of a v2.7.1 checkout (with its include/ submodules) to OUTPUT,
applies the Android changes below, writes version.h/buildenv.h and the recipe hash
CMakeLists.txt checks. Same approach as ../dxvk_android/prepare.py (DXVK 1.9.2b).
"""
import argparse
import hashlib
import pathlib
import shutil
import subprocess

PIN = "c3dd74be6baec53786d4e064a572185b70347a17"  # tag v2.7.1
parser = argparse.ArgumentParser()
parser.add_argument("source", type=pathlib.Path)
parser.add_argument("output", type=pathlib.Path)
args = parser.parse_args()
revision = subprocess.check_output(["git", "-C", str(args.source), "rev-parse", "HEAD"], text=True).strip()
if revision != PIN:
    raise SystemExit("Unexpected DXVK revision: " + revision)
for header in ("include/vulkan/include/vulkan/vulkan.h", "include/spirv/include/spirv/unified1/spirv.hpp",
               "include/native/directx/d3d9.h"):
    if not (args.source / header).exists():
        raise SystemExit("Missing submodule header (git submodule update --init): " + header)
if args.output.exists():
    shutil.rmtree(args.output / "src", ignore_errors=True)
args.output.mkdir(parents=True, exist_ok=True)
ignore = shutil.ignore_patterns(".git")
for directory in ("src", "include"):
    shutil.copytree(args.source / directory, args.output / directory, dirs_exist_ok=True, ignore=ignore)
shutil.copy2(args.source / "LICENSE", args.output / "LICENSE")

def replace(path, old, new):
    file = args.output / path
    text = file.read_text()
    if old not in text:
        raise SystemExit("Patch mismatch: " + path)
    file.write_text(text.replace(old, new, 1))

# --- WSI: an "Android" driver (android_wsi.cpp), the default when DXVK_WSI_DRIVER is unset.
replace("src/wsi/wsi_platform.h", "#if defined(DXVK_WSI_GLFW)\n  extern WsiBootstrap GlfwWSI;\n#endif\n",
        "#if defined(DXVK_WSI_GLFW)\n  extern WsiBootstrap GlfwWSI;\n#endif\n#if defined(DXVK_WSI_ANDROID)\n  extern WsiBootstrap AndroidWSI;\n#endif\n")
replace("src/wsi/wsi_platform.cpp", "#if defined(DXVK_WSI_GLFW)\n    &GlfwWSI,\n#endif\n",
        "#if defined(DXVK_WSI_GLFW)\n    &GlfwWSI,\n#endif\n#if defined(DXVK_WSI_ANDROID)\n    &AndroidWSI,\n#endif\n")
replace("src/wsi/wsi_platform.cpp", "#if defined(DXVK_WSI_WIN32)\n        hint = \"Win32\";\n#else",
        "#if defined(DXVK_WSI_WIN32)\n        hint = \"Win32\";\n#elif defined(DXVK_WSI_ANDROID)\n        hint = \"Android\";\n#else")

# --- Vulkan: the driver chosen in the launcher (system loader or adrenotools), see android_wsi.cpp.
replace("src/vulkan/vulkan_loader.cpp", "  LibraryLoader::LibraryLoader() {\n    std::tie(m_library, m_getInstanceProcAddr) = loadVulkanLibrary();\n  }",
        "  LibraryLoader::LibraryLoader() {\n    // Android: the driver chosen in the launcher (system or adrenotools), see android_wsi.cpp.\n"
        "    m_library = nullptr;\n    m_getInstanceProcAddr = dxvkAndroidGetInstanceProcAddr();\n  }")
replace("src/vulkan/vulkan_loader.cpp", "namespace dxvk::vk {\n",
        "extern \"C\" PFN_vkGetInstanceProcAddr dxvkAndroidGetInstanceProcAddr();\n\nnamespace dxvk::vk {\n")

# --- Presenter: Android reports VK_SUBOPTIMAL_KHR for every landscape present (the
# image is not pre-rotated; the compositor rotates it). 2.7.1 recreates the swap chain
# on any status other than VK_SUCCESS: keep using a suboptimal swap chain.
replace("src/dxvk/dxvk_presenter.cpp", "    if (m_acquireStatus != VK_SUCCESS && m_swapchain)\n",
        "    if (m_acquireStatus == VK_SUBOPTIMAL_KHR)\n      m_acquireStatus = VK_SUCCESS;\n\n    if (m_acquireStatus != VK_SUCCESS && m_swapchain)\n")
replace("src/dxvk/dxvk_presenter.cpp", "    if (status == VK_SUCCESS) {\n      PresenterSync& nextSync",
        "    if (status == VK_SUCCESS || status == VK_SUBOPTIMAL_KHR) {\n      PresenterSync& nextSync")
replace("src/dxvk/dxvk_presenter.cpp", "    std::lock_guard lock(m_surfaceMutex);\n\n    if (status != VK_SUCCESS) {\n",
        "    std::lock_guard lock(m_surfaceMutex);\n\n    if (status == VK_SUBOPTIMAL_KHR)\n      status = VK_SUCCESS;\n\n    if (status != VK_SUCCESS) {\n")
# The surface keeps a reference to its ANativeWindow until DXVK destroys it (android_wsi.cpp).
replace("src/dxvk/dxvk_presenter.cpp", "  void Presenter::destroySurface() {\n    m_vki->vkDestroySurfaceKHR(m_vki->instance(), m_surface, nullptr);\n",
        "  void Presenter::destroySurface() {\n    if (m_surface == VK_NULL_HANDLE)\n      return;\n\n"
        "    m_vki->vkDestroySurfaceKHR(m_vki->instance(), m_surface, nullptr);\n    dxvkAndroidSurfaceDestroyed(m_surface);\n")
replace("src/dxvk/dxvk_presenter.cpp", "namespace dxvk {\n",
        "extern \"C\" void dxvkAndroidSurfaceDestroyed(VkSurfaceKHR surface);\n\nnamespace dxvk {\n")

# --- EDID: no libdisplay-info on Android; the Android WSI returns no EDID anyway.
(args.output / "src/wsi/wsi_edid.cpp").write_text(
    '#include "wsi_edid.h"\n\nnamespace dxvk::wsi {\n\n'
    '  // Android port: built without libdisplay-info, the WSI reports no EDID.\n'
    '  std::optional<WsiDisplayMetadata> parseColorimetryInfo(const WsiEdidData&) {\n'
    '    return std::nullopt;\n  }\n\n}\n')

# --- Log: warnings and errors to logcat (tag DXVK), or to the game log when the runtime provides one.
replace("src/util/log/log.cpp", '#include "log.h"\n',
        '#include "log.h"\n#ifdef __ANDROID__\n#include <android/log.h>\n'
        'extern "C" __attribute__((weak)) int nfsRuntimeLog(int, const char*, const char*, ...);\n#endif\n')
replace("src/util/log/log.cpp", "          std::cerr << adjusted;\n",
        "          std::cerr << adjusted;\n#ifdef __ANDROID__\n"
        "          if (level >= LogLevel::Warn)\n"
        "            (nfsRuntimeLog ? nfsRuntimeLog : __android_log_print)(level >= LogLevel::Error ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN,\n"
        "              \"DXVK\", \"%s\", line.c_str());\n#endif\n")

# --- Adreno 610 / Mobile Vulkan 1.3+ compatibility: log adapter choice/rejection and relax optional desktop features
replace("src/dxvk/dxvk_device_filter.cpp",
        '    Logger::info(str::format("Found device: ",',
        '    Logger::warn(str::format("Found device: ",')
replace("src/dxvk/dxvk_device_filter.cpp",
        '      Logger::info(str::format("  Skipping: ", compatError));',
        '      Logger::warn(str::format("  Skipping: ", compatError));')
for feat in [
    "ENABLE_FEATURE(core.features, depthClamp, true)",
    "ENABLE_FEATURE(core.features, dualSrcBlend, true)",
    "ENABLE_FEATURE(core.features, fillModeNonSolid, true)",
    "ENABLE_FEATURE(core.features, geometryShader, true)",
    "ENABLE_FEATURE(core.features, imageCubeArray, true)",
    "ENABLE_FEATURE(core.features, multiDrawIndirect, true)",
    "ENABLE_FEATURE(core.features, multiViewport, true)",
    "ENABLE_FEATURE(core.features, occlusionQueryPrecise, true)",
    "ENABLE_FEATURE(core.features, sampleRateShading, true)",
    "ENABLE_FEATURE(core.features, shaderClipDistance, true)",
    "ENABLE_FEATURE(core.features, shaderCullDistance, true)",
    "ENABLE_FEATURE(core.features, shaderImageGatherExtended, true)",
    "ENABLE_FEATURE(core.features, shaderInt64, true)",
    "ENABLE_FEATURE(vk12, samplerMirrorClampToEdge, true)",
    "ENABLE_FEATURE(vk13, shaderDemoteToHelperInvocation, true)",
    "ENABLE_EXT_FEATURE(extRobustness2, robustBufferAccess2, true)",
    "ENABLE_EXT_FEATURE(extRobustness2, nullDescriptor, true)",
]:
    replace("src/dxvk/dxvk_device_info.cpp", feat, feat.replace(", true)", ", false)"))

# --- MGR_DXVK_FP16 (default ON): inject SPIR-V RelaxedPrecision on fragment shader float32 ALU/sample results
#     so Adreno 610 runs fragment shaders at 2x FP16 ALU rate with half the register pressure.
replace("src/dxvk/dxvk_shader.cpp", '''    // Emit input decorations for flat shading as necessary
    if (m_info.stage == VK_SHADER_STAGE_FRAGMENT_BIT && state.fsFlatShading)
      emitFlatShadingDeclarations(spirvCode, m_info.flatShadingInputs);

    return spirvCode;''', '''    // Emit input decorations for flat shading as necessary
    if (m_info.stage == VK_SHADER_STAGE_FRAGMENT_BIT && state.fsFlatShading)
      emitFlatShadingDeclarations(spirvCode, m_info.flatShadingInputs);

    static const bool fp16Frag = [] {
      const char* v = std::getenv("MGR_DXVK_FP16");
      return v && std::atoi(v) != 0;
    }();
    if (fp16Frag && m_info.stage == VK_SHADER_STAGE_FRAGMENT_BIT) {
      const uint32_t* words = spirvCode.data();
      size_t count = spirvCode.dwords();
      if (count > 5) {
        std::unordered_set<uint32_t> floatTypes;
        uint32_t f32Id = 0;
        size_t insertPos = 0;
        bool inFunc = false;
        std::unordered_set<uint32_t> keepFp32;
        std::unordered_set<uint32_t> alreadyRelaxed;
        // Passo 1: proteger IDs usados em coordenadas de textura, depth-compare, divisoes e outputs de profundidade
        for (size_t i = 5; i < count; ) {
          uint32_t w = words[i];
          uint32_t op = w & 0xFFFFu;
          uint32_t len = w >> 16;
          if (len == 0 || i + len > count) break;
          if (op == spv::OpDecorate && len >= 3 && words[i + 2] == spv::DecorationRelaxedPrecision)
            alreadyRelaxed.insert(words[i + 1]);
          if (op == spv::OpDecorate && len >= 4 && words[i + 2] == spv::DecorationBuiltIn)
            keepFp32.insert(words[i + 1]);
          if (insertPos == 0 && (op == spv::OpTypeVoid || op == spv::OpTypeBool || op == spv::OpTypeInt ||
              op == spv::OpTypeFloat || op == spv::OpTypeVector || op == spv::OpTypeMatrix ||
              op == spv::OpTypeImage || op == spv::OpTypeSampler || op == spv::OpTypeSampledImage ||
              op == spv::OpTypeArray || op == spv::OpTypeStruct || op == spv::OpTypePointer ||
              op == spv::OpTypeFunction))
            insertPos = i;
          if (op == spv::OpTypeFloat && len >= 3 && words[i + 2] == 32) {
            f32Id = words[i + 1];
            floatTypes.insert(f32Id);
          } else if (op == spv::OpTypeVector && len >= 4 && words[i + 2] == f32Id && f32Id != 0) {
            floatTypes.insert(words[i + 1]);
          } else if (op == spv::OpImageSampleImplicitLod || op == spv::OpImageSampleExplicitLod ||
                     op == spv::OpImageSampleDrefImplicitLod || op == spv::OpImageSampleDrefExplicitLod ||
                     op == spv::OpImageSampleProjImplicitLod || op == spv::OpImageSampleProjExplicitLod ||
                     op == spv::OpImageFetch || op == spv::OpImageGather || op == spv::OpImageDrefGather) {
            // Proteger coordenadas e dref (operandos a partir de words[i+4]) para evitar banding/shadow-acne!
            for (uint32_t k = 4; k < len; ++k) keepFp32.insert(words[i + k]);
            if (len >= 3) keepFp32.insert(words[i + 2]);
          } else if (op == spv::OpFOrdLessThan || op == spv::OpFOrdGreaterThan ||
                     op == spv::OpFOrdLessThanEqual || op == spv::OpFOrdGreaterThanEqual ||
                     op == spv::OpFUnordLessThan || op == spv::OpFUnordGreaterThan ||
                     op == spv::OpFDiv) {
            for (uint32_t k = 3; k < len; ++k) keepFp32.insert(words[i + k]);
            if (len >= 3) keepFp32.insert(words[i + 2]);
          }
          i += len;
        }
        // Passo 2: decorar apenas ALU pura de iluminacao/cor que nao alimenta UV/depth-compare
        std::vector<uint32_t> relaxIds;
        for (size_t i = 5; i < count; ) {
          uint32_t w = words[i];
          uint32_t op = w & 0xFFFFu;
          uint32_t len = w >> 16;
          if (len == 0 || i + len > count) break;
          if (op == spv::OpFunction) inFunc = true;
          else if (op == spv::OpFunctionEnd) inFunc = false;
          else if (inFunc && len >= 3) {
            switch (op) {
              case spv::OpFAdd: case spv::OpFSub: case spv::OpFMul:
              case spv::OpFNegate: case spv::OpDot: case spv::OpVectorTimesScalar:
              case spv::OpMatrixTimesVector: case spv::OpExtInst:
                if (floatTypes.count(words[i + 1]) && !alreadyRelaxed.count(words[i + 2]) && !keepFp32.count(words[i + 2])) {
                  alreadyRelaxed.insert(words[i + 2]);
                  relaxIds.push_back(words[i + 2]);
                }
                break;
              default: break;
            }
          }
          i += len;
        }
        if (insertPos >= 5 && !relaxIds.empty()) {
          std::vector<uint32_t> patched;
          patched.reserve(count + relaxIds.size() * 3);
          patched.insert(patched.end(), words, words + insertPos);
          for (uint32_t id : relaxIds) {
            patched.push_back((3u << 16) | uint32_t(spv::OpDecorate));
            patched.push_back(id);
            patched.push_back(uint32_t(spv::DecorationRelaxedPrecision));
          }
          patched.insert(patched.end(), words + insertPos, words + count);
          spirvCode = SpirvCodeBuffer(uint32_t(patched.size()), patched.data());
        }
      }
    }

    return spirvCode;''')

(args.output / "version.h").write_text('#pragma once\n\n#define DXVK_VERSION "v2.7.1-android-arm64"\n')
# --- Frame Interpolation (DXVK_FI=1) hook in D3D9SwapChainEx::PresentImage
replace("src/d3d9/d3d9_swapchain.h",
        '#include "../dxvk/dxvk_swapchain_blitter.h"\n',
        '#include "../dxvk/dxvk_swapchain_blitter.h"\n#include "present_fi.h"\n')
replace("src/d3d9/d3d9_swapchain.h",
        '    Rc<DxvkSwapchainBlitter>  m_blitter;\n',
        '    Rc<DxvkSwapchainBlitter>  m_blitter;\n    Rc<DxvkPresentFi>         m_presentFi;\n')
replace("src/d3d9/d3d9_swapchain.cpp",
        '    m_wctx->presenter->setSyncInterval(presentInterval);\n',
        '    if (DxvkPresentFi::enabled()) presentInterval = std::max(presentInterval, 1u);\n    m_wctx->presenter->setSyncInterval(presentInterval);\n')
replace("src/d3d9/d3d9_swapchain.cpp", '''    // Presentation semaphores and WSI swap chain image
    PresenterSync sync = { };
    Rc<DxvkImage> backBuffer;

    status = m_wctx->presenter->acquireNextImage(sync, backBuffer);''', '''    // Optional Frame Interpolation (DXVK_FI=1): apresenta 1 quadro gerado entre o anterior e o atual
    if (DxvkPresentFi::enabled() && m_presentFi == nullptr)
      m_presentFi = new DxvkPresentFi(m_device);
    bool fiActive = m_presentFi != nullptr;
    bool fiGenerate = fiActive ? m_presentFi->beginFrame(swapImageView) : false;

    if (fiGenerate) {
      PresenterSync genSync = { };
      Rc<DxvkImage> genBack;
      VkResult genSt = m_wctx->presenter->acquireNextImage(genSync, genBack);
      if (genSt >= 0 && genSt != VK_NOT_READY) {
        VkRect2D srcRectG = {
          {  int32_t(m_srcRect.left),                    int32_t(m_srcRect.top)                    },
          { uint32_t(m_srcRect.right - m_srcRect.left), uint32_t(m_srcRect.bottom - m_srcRect.top) } };
        VkRect2D dstRectG = {
          {  int32_t(m_dstRect.left),                    int32_t(m_dstRect.top)                    },
          { uint32_t(m_dstRect.right - m_dstRect.left), uint32_t(m_dstRect.bottom - m_dstRect.top) } };
        m_wctx->frameId += 1;
        DxvkImageViewKey viewInfoG;
        viewInfoG.viewType = VK_IMAGE_VIEW_TYPE_2D; viewInfoG.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
        viewInfoG.format = genBack->info().format; viewInfoG.aspects = VK_IMAGE_ASPECT_COLOR_BIT;
        viewInfoG.mipIndex = 0u; viewInfoG.mipCount = 1u; viewInfoG.layerIndex = 0u; viewInfoG.layerCount = 1u;
        m_parent->EmitCs([
          cDevice    = m_device,
          cPresenter = m_wctx->presenter,
          cBlitter   = m_blitter,
          cFi        = m_presentFi,
          cSrcView   = swapImageView,
          cSrcRect   = srcRectG,
          cDstView   = genBack->createView(viewInfoG),
          cDstRect   = dstRectG,
          cSync      = genSync,
          cFrameId   = m_wctx->frameId,
          cLatency   = m_latencyTracker
        ] (DxvkContext* ctx) {
          auto cmd = ctx->beginExternalRendering();
          auto genView = cFi->record(cmd, cSrcView, true);
          cBlitter->present(cmd, cDstView, cDstRect, genView ? genView : cSrcView, cSrcRect);
          ctx->synchronizeWsi(cSync);
          ctx->flushCommandList(nullptr, nullptr);
          cDevice->presentImage(cPresenter, nullptr, cFrameId, nullptr);
        });
        m_parent->FlushCsChunk();
      } else {
        fiGenerate = false;
      }
    }

    // Presentation semaphores and WSI swap chain image
    PresenterSync sync = { };
    Rc<DxvkImage> backBuffer;

    status = m_wctx->presenter->acquireNextImage(sync, backBuffer);''')
replace("src/d3d9/d3d9_swapchain.cpp", '''        // Blit back buffer onto Vulkan swap chain
        auto contextObjects = ctx->beginExternalRendering();

        cBlitter->present(contextObjects,
          cDstView, cDstRect, cSrcView, cSrcRect);''', '''        // Blit back buffer onto Vulkan swap chain (atualiza historico do FI se nao gerou quadro)
        auto contextObjects = ctx->beginExternalRendering();
        if (cFi != nullptr && !cFiGenerated)
          cFi->record(contextObjects, cSrcView, false);

        cBlitter->present(contextObjects,
          cDstView, cDstRect, cSrcView, cSrcRect);''')
replace("src/d3d9/d3d9_swapchain.cpp", '''        cBlitter        = m_blitter,
        cColorSpace     = m_colorspace,''', '''        cBlitter        = m_blitter,
        cFi             = m_presentFi,
        cFiGenerated    = fiGenerate,
        cColorSpace     = m_colorspace,''')
replace("src/d3d9/d3d9_swapchain.cpp", '''        cDevice->presentImage(cPresenter, cLatency, cFrameId, nullptr);
      });''', '''        cDevice->presentImage(cPresenter, cLatency, cFrameId, nullptr);
        if (cFi != nullptr) cFi->endFrame(cFiGenerated);
      });''')
# --- Bonfire (DS1 PC): features que drivers Mali (r40p0, PanVK) e Adreno antigos nao expoem.
# Antes eram editadas a mao em pc/build/dxvk2-mali; agora fazem parte da receita reproduzivel.
# BCn fica opcional porque o runtime do DS1 converte DXT -> RGBA8 quando o driver nao tem BCn.
DEVINFO = "src/dxvk/dxvk_device_info.cpp"
replace(DEVINFO, "ENABLE_FEATURE(core.features, depthBiasClamp, true)",
        "ENABLE_FEATURE(core.features, depthBiasClamp, false)")
replace(DEVINFO, "ENABLE_FEATURE(core.features, textureCompressionBC, true)",
        "ENABLE_FEATURE(core.features, textureCompressionBC, false)")
replace(DEVINFO, "ENABLE_EXT_FEATURE(khrMaintenance5, maintenance5, true)",
        "ENABLE_EXT_FEATURE(khrMaintenance5, maintenance5, false)")
replace(DEVINFO, "ENABLE_EXT(khrPipelineLibrary, true)",
        "ENABLE_EXT(khrPipelineLibrary, false)")
# VK_EXT_full_screen_exclusive e so de Win32: o driver Qualcomm (Adreno 8xx, 0.891) anuncia a extensao de
# dispositivo, mas vkGetPhysicalDeviceSurfacePresentModes2EXT fica nulo no Android -> SIGSEGV pc=0 em
# Presenter::getSupportedPresentModes ao criar a swapchain. Nunca habilitar no Android.
replace(DEVINFO, "      ENABLE_EXT(extFullScreenExclusive, false),\n",
        "      /* extFullScreenExclusive: desativado no Android (Bonfire) */\n")

(args.output / "buildenv.h").write_text('#pragma once\n\n#define DXVK_TARGET "aarch64"\n#define DXVK_COMPILER "clang"\n'
                                        '#define DXVK_COMPILER_VERSION __clang_version__\n')
(args.output / "PINNED_REVISION").write_text(PIN + "\n")
(args.output / "ANDROID_PREPARE_SHA256").write_text(hashlib.sha256(pathlib.Path(__file__).read_bytes()).hexdigest() + "\n", encoding="ascii")
print("Prepared DXVK " + PIN)
