#pragma once

#include <cstdlib>
#include <filesystem>
#include <memory>
#include <string>

#include <rex/cvar.h>
#include <rex/logging.h>
#include <rex/rex_app.h>

#if defined(__ANDROID__)
#include <rex/main_android.h>
#endif

// Base comum para Dark Souls 1 (ds1) e Dark Souls II (ds2) no ReXGlue Android.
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
    if (config.gpu_plugin.empty()) {
      config.gpu_plugin = "xenos";
    }
  }

  void OnPostSetup() override {
    rex::cvar::SetFlagByName("gpu_allow_invalid_fetch_constants", "true");
    REXLOG_INFO("souls({}): boot pronto | data={} | user_data={}",
                app_id_, game_data_root().string(), user_data_root().string());
  }

 private:
  const char* app_id_;
  const char* game_subdir_;
  const char* xex_filename_;
};
