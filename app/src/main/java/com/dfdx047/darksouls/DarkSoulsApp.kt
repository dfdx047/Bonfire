package com.dfdx047.darksouls

import android.app.Application
import com.dfdx047.darksouls.data.AppLog
import com.dfdx047.darksouls.data.AppPaths

class DarkSoulsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppPaths.init(this)
        AppLog.i("app", "DarkSoulsAndroid ${BuildConfig.VERSION_NAME} iniciado")
    }

    companion object {
        const val DEVELOPER = "DFD"
        const val GITHUB_URL = "https://github.com/dfdx047"
        const val DISCORD_URL = "https://discord.gg/dfdx047"
        const val YOUTUBE_URL = "https://youtube.com/@dfdx047"
        const val REXGLUE_URL = "https://github.com/rexglue/rexglue-sdk"
    }
}
