// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.util.Log
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLog {
    private const val TAG = "Bonfire"
    private const val MAX_BYTES = 512L * 1024L
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun i(scope: String, msg: String) {
        Log.i(TAG, "[$scope] $msg")
        write("I", scope, msg, null)
    }

    fun w(scope: String, msg: String, err: Throwable? = null) {
        Log.w(TAG, "[$scope] $msg", err)
        write("W", scope, msg, err)
    }

    fun e(scope: String, msg: String, err: Throwable? = null) {
        Log.e(TAG, "[$scope] $msg", err)
        write("E", scope, msg, err)
    }

    @Synchronized
    private fun write(level: String, scope: String, msg: String, err: Throwable?) {
        try {
            val file = AppPaths.appLog
            file.parentFile?.mkdirs()
            if (file.isFile && file.length() > MAX_BYTES) {
                val prev = java.io.File(file.parentFile, "app.prev.log")
                prev.delete()
                file.renameTo(prev)
            }
            FileWriter(file, true).use { fw ->
                fw.append("${fmt.format(Date())} $level/$scope: $msg\n")
                if (err != null) {
                    val sw = StringWriter()
                    err.printStackTrace(PrintWriter(sw))
                    fw.append(sw.toString())
                }
            }
        } catch (_: Throwable) {
        }
    }
}
