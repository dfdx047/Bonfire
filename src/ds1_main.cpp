#include "generated/ds1/ds1_init.h"
#include "souls_app.h"

class Ds1App : public SoulsApp {
 public:
  static std::unique_ptr<rex::ui::WindowedApp> Create(rex::ui::WindowedAppContext& ctx) {
    return std::make_unique<Ds1App>(ctx);
  }
  explicit Ds1App(rex::ui::WindowedAppContext& ctx)
      : SoulsApp(ctx, "ds1", "ds1", "default.xex", PPCImageConfig) {}
};

REX_DEFINE_APP(ds1, Ds1App::Create)
