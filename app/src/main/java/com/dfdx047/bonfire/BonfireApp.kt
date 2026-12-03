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
        const val DEVELOPER = "DFD"
        const val GITHUB_URL = "https://github.com/dfdx047"
        const val DISCORD_URL = "https://discord.gg/dfdx047"
        const val YOUTUBE_URL = "https://youtube.com/@dfdx047"
        const val REXGLUE_URL = "https://github.com/rexglue/rexglue-sdk"
    }
}
