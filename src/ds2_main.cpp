// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "generated/ds2/ds2_init.h"
#include "souls_app.h"

class Ds2App : public SoulsApp {
 public:
  static std::unique_ptr<rex::ui::WindowedApp> Create(rex::ui::WindowedAppContext& ctx) {
    return std::make_unique<Ds2App>(ctx);
  }
  explicit Ds2App(rex::ui::WindowedAppContext& ctx)
      : SoulsApp(ctx, "ds2", "ds2", "Default.xex", PPCImageConfig) {}
};

REX_DEFINE_APP(ds2, Ds2App::Create)
