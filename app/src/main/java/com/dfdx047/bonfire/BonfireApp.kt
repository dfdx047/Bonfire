// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire

import android.app.Application
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths

class BonfireApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppPaths.init(this)
        AppLog.i("app", "Bonfire ${BuildConfig.VERSION_NAME} iniciado")
    }

    companion object {
        const val DEVELOPER = "DFD (dfdx047)"
        const val GITHUB_URL = "https://github.com/dfdx047/Bonfire"
        const val DISCORD_URL = "https://discord.gg/dfdx047"
        const val YOUTUBE_URL = "https://youtube.com/@dfdx047"
        const val REXGLUE_URL = "https://github.com/rexglue/rexglue-sdk"
    }
}
