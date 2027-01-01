// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object Http {
    private const val USER_AGENT = "Bonfire-Launcher/0.4"

    fun getText(url: String, timeoutMs: Int = 15_000): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun download(url: String, dst: File, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        dst.parentFile?.mkdirs()
        var current = url
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: error("Redirect sem Location")
                conn.disconnect()
                current = URL(URL(current), loc).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("HTTP $code")
            }
            val total = conn.contentLengthLong
            try {
                conn.inputStream.use { input ->
                    FileOutputStream(dst).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        error("Muitos redirecionamentos")
    }
}
