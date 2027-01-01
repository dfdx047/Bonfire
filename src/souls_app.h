// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#pragma once

#include <cstdlib>
#include <filesystem>
#include <memory>
#include <string>

#include <rex/cvar.h>
#include <rex/filesystem/devices/host_path_device.h>
#include <rex/filesystem/vfs.h>
#include <rex/logging.h>
#include <rex/rex_app.h>
#include <rex/runtime.h>
#include <rex/system/achievement_manager.h>
#include <rex/system/kernel_state.h>
#include <rex/system/xam/content_manager.h>
#include <rex/ui/overlay/achievement_notification.h>

#if defined(__ANDROID__)
#include <rex/main_android.h>
#include "ds1_bdt_overlay_device.h"
void SoulsNotifyAchievementUnlocked(uint32_t id, uint32_t image_id, uint32_t score,
                                    const std::string& label, const std::string& desc);
#endif

#if defined(SOULS_RENUT)
#include "renut_engine/gpu/banjo_renut_select.h"
#include "renut_engine/gpu/overlay/app_integration.h"
bool SwordManRenutDeviceSupported(std::string* why = nullptr);  // src/renut/renut_glue.cpp
#endif

// Base comum para Dark Souls 1 (ds1) e Dark Souls II (ds2) no ReXGlue Android.
REXCVAR_DEFINE_BOOL(souls_ptbr_pack, false, "Souls",
                    "Monta o pacote opcional de traducao/dublagem PT-BR sobre game: sem "
                    "substituir os arquivos originais do jogo");

class SoulsApp : public rex::ReXApp {
 public:
  SoulsApp(rex::ui::WindowedAppContext& ctx,
           const char* app_name,
           const char* game_subdir,
           const char* xex_filename,
           const rex::PPCImageInfo& image_info)
      : rex::ReXApp(ctx, app_name, image_info),
        app_id_(app_name),
        game_subdir_(game_subdir),
        xex_filename_(xex_filename) {}

 protected:
  void OnConfigurePaths(rex::PathConfig& paths) override {
#if defined(__ANDROID__)
    const auto app_dir = rex::GetAndroidAppDirectory();
    if (paths.game_data_root.empty()) {
      paths.game_data_root = app_dir / "games" / game_subdir_;
    }
    if (const char* fd = std::getenv("SOULS_ISO_FD"); fd && *fd) {
      paths.game_data_root = std::string("/proc/self/fd/") + fd;
    }
    if (paths.user_data_root.empty()) {
      paths.user_data_root = app_dir / "user_data" / app_id_;
    }
    paths.cache_root = paths.user_data_root / "cache";
    std::error_code ec;
    std::filesystem::create_directories(paths.user_data_root, ec);
    std::filesystem::create_directories(paths.cache_root, ec);
#else
    (void)paths;
#endif
  }

  void OnLoadXexImage(std::string& xex_image) override {
    xex_image = std::string("game:\\") + xex_filename_;
  }

  void OnPreSetup(rex::RuntimeConfig& config) override {
#if defined(SOULS_RENUT)
    if (banjo::renut_gpu::Active() && !SwordManRenutDeviceSupported()) banjo::renut_gpu::detail::g_active = -1;
    if (banjo::renut_gpu::Active()) {
      renut::gpu::ConfigureRuntime(config);
      REXLOG_INFO("graficos: Direct3D nativo (renut), sem GPU emulada");
      return;
    }
#endif
    if (config.gpu_plugin.empty()) {
      config.gpu_plugin = "xenos";
    }
  }

#if defined(SOULS_RENUT)
  std::optional<rex::PathConfig> OnFinalizePaths(const rex::PathConfig& defaults,
                                                 std::function<void(rex::PathConfig)> resume) override {
    if (banjo::renut_gpu::Active() &&
        !renut::gpu::StartRenderer(app_context(), [this] { return imgui_drawer(); })) {
      throw std::runtime_error("renut: o renderizador nao arrancou");
    }
    return ReXApp::OnFinalizePaths(defaults, std::move(resume));
  }
  std::unique_ptr<rex::ui::ImmediateDrawer> OnCreateImmediateDrawer() override {
    if (banjo::renut_gpu::Active()) return renut::gpu::CreateOverlayDrawer();
    return ReXApp::OnCreateImmediateDrawer();
  }
  void OnWindowPixelSizeChanged(uint32_t width, uint32_t height) override {
    ReXApp::OnWindowPixelSizeChanged(width, height);
    if (banjo::renut_gpu::Active()) renut::gpu::OnWindowResized();
  }
  void OnShutdown() override {
    if (banjo::renut_gpu::Active()) renut::gpu::ShutdownRenderer();
  }
#endif

  std::unique_ptr<rex::ui::AchievementNotificationDialog>
  CreateAchievementNotificationDialog() override {
#if defined(__ANDROID__)
    // Suppress the overlapping ImGui toast; Android displays a native themed floating banner + chime.
    return nullptr;
#else
    return rex::ReXApp::CreateAchievementNotificationDialog();
#endif
  }

  void OnPostSetup() override {
    rex::cvar::SetFlagByName("gpu_allow_invalid_fetch_constants", "true");
    // Auto-install any Xbox 360 STFS DLC / Compatibility Pack packages placed in <game>/dlc or <user_data>/dlc.
    if (auto* rt = runtime()) {
      if (auto* ks = rt->kernel_state()) {
        if (auto* cm = ks->content_manager()) {
          const uint32_t tid = ks->title_id();
          const auto check_dir = [&](const std::filesystem::path& dir) {
            std::error_code ec;
            if (!std::filesystem::is_directory(dir, ec)) return;
            for (const auto& entry : std::filesystem::directory_iterator(dir, ec)) {
              if (!entry.is_regular_file(ec)) continue;
              const auto fname = entry.path().filename().string();
              if (fname.empty() || fname[0] == '.') continue;
              char tid_buf[16];
              std::snprintf(tid_buf, sizeof(tid_buf), "%08X", tid);
              const auto installed_dir =
                  user_data_root() / "0000000000000000" / tid_buf / "00000002" / fname;
              if (std::filesystem::is_directory(installed_dir, ec)) {
                continue;
              }
              REXLOG_INFO("souls({}): installing STFS content package {} ...", app_id_, fname);
              const auto res = cm->InstallContent(entry.path());
              REXLOG_INFO("souls({}): InstallContent({}) -> 0x{:08X}", app_id_, fname, res);
            }
          };
          check_dir(game_data_root() / "dlc");
          check_dir(user_data_root() / "dlc");
#if defined(__ANDROID__)
          check_dir(rex::GetAndroidAppDirectory() / app_id_ / "dlc");
          check_dir(rex::GetAndroidAppDirectory() / "user_data" / app_id_ / "dlc");
#endif
        }
#if defined(__ANDROID__)
        // Non-destructive PT-BR translation/dubbing overlay: mounted on top of game:
        // from <appDir>/mods/<game>/ptbr (or built-in PT-BR BHD5/BDT overlay for DS1).
        if (REXCVAR_GET(souls_ptbr_pack)) {
          if (auto* fs = runtime()->file_system()) {
            const auto mod_dir = rex::GetAndroidAppDirectory() / "mods" / app_id_ / "ptbr";
            std::error_code ec;
            std::string game_mount;
            const bool has_mod_dir =
                std::filesystem::is_directory(mod_dir, ec) &&
                std::filesystem::directory_iterator(mod_dir, ec) !=
                    std::filesystem::directory_iterator();
            if (fs->FindSymbolicLink("game:", game_mount)) {
              const bool is_ds1 = (std::string(app_id_) == "ds1");
              std::filesystem::path builtin_dir;
              if (const char* builtin = std::getenv("SOULS_BUILTIN_PTBR_DIR");
                  is_ds1 && builtin && *builtin && std::filesystem::is_directory(builtin, ec)) {
                builtin_dir = builtin;
              }
              // DS1: tudo passa pela camada que filtra os dvdbnd inteiros. Montar a pasta do pacote direto sobre o
              // jogo trocaria também parâmetros, eventos e mapas pelos de outra revisão.
              if (has_mod_dir && !is_ds1) {
                auto overlay = std::make_unique<rex::filesystem::HostPathDevice>(
                    game_mount, mod_dir, /*read_only=*/true);
                if (overlay->Initialize() && fs->RegisterOverlayDevice(std::move(overlay))) {
                  REXLOG_INFO("souls({}): pacote PT-BR/dublagem montado em overlay sobre {} ({})",
                              app_id_, game_mount, mod_dir.string());
                }
              } else if (is_ds1) {
                const std::filesystem::path bdt_overlay_dir = has_mod_dir ? mod_dir : builtin_dir;
                if (!bdt_overlay_dir.empty()) {
                  auto bdt_overlay = std::make_unique<souls::ds1_overlay::Ds1BdtOverlayDevice>(
                      game_mount, fs, bdt_overlay_dir, builtin_dir);
                  if (bdt_overlay->Initialize()) {
                    const size_t patched = bdt_overlay->patched_count();
                    if (fs->RegisterOverlayDevice(std::move(bdt_overlay))) {
                      REXLOG_INFO(
                          "souls(ds1): camada de traducao montada sobre os dvdbnd ({} entradas, {})",
                          patched, bdt_overlay_dir.string());
                    }
                  } else {
                    REXLOG_WARN("souls(ds1): falha ao inicializar overlay BHD5/BDT de {}",
                                bdt_overlay_dir.string());
                  }
                }
              }
            }
          }
        }
#endif
#if defined(__ANDROID__)
        ach_listener_ = ks->achievements().RegisterNotificationCallback(
            [](const rex::system::AchievementEvent& ev) {
              SoulsNotifyAchievementUnlocked(ev.achievement.id, ev.achievement.image_id,
                                             ev.achievement.gamerscore, ev.achievement.label,
                                             ev.achievement.description);
            });
#endif
      }
    }
    REXLOG_INFO("souls({}): boot pronto | data={} | user_data={}",
                app_id_, game_data_root().string(), user_data_root().string());
  }

 private:
  const char* app_id_;
  const char* game_subdir_;
  const char* xex_filename_;
  rex::system::AchievementListenerHandle ach_listener_ = 0;
};
