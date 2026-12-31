// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dfdx047.bonfire.LauncherActivity
import com.dfdx047.bonfire.R

/**
 * Gerencia o canal e o disparo de notificacoes locais do Android quando uma nova versao
 * do Bonfire e detectada no GitHub Releases.
 */
object UpdateNotifier {
    const val CHANNEL_ID = "bonfire_updates"
    const val NOTIFICATION_ID = 60201
    const val EXTRA_OPEN_UPDATE = "com.dfdx047.bonfire.EXTRA_OPEN_UPDATE"

    private const val PREFS_NAME = "bonfire_update_notif"
    private const val KEY_LAST_TAG = "last_notified_tag"
    private const val KEY_PERM_ASKED = "notif_perm_asked"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.update_notif_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.update_notif_channel_desc)
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun shouldRequestPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (canPostNotifications(context)) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_PERM_ASKED, false)
    }

    fun markPermissionRequested(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PERM_ASKED, true)
            .apply()
    }

    /**
     * Dispara a notificacao de atualizacao disponivel. Evita re-notificar a mesma tag
     * repetidamente a menos que [force] seja true.
     * @return true se a notificacao foi postada.
     */
    fun notifyUpdateAvailable(context: Context, info: AppUpdateInfo, force: Boolean = false): Boolean {
        if (!info.isNewer && !force) return false
        ensureChannel(context)
        if (!canPostNotifications(context)) {
            AppLog.i("updater", "Notificacao de update (${info.tag}) ignorada: permissao POST_NOTIFICATIONS ausente")
            return false
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastTag = prefs.getString(KEY_LAST_TAG, null)
        if (!force && lastTag == info.tag) {
            return false
        }

        val tapIntent = Intent(context, LauncherActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(EXTRA_OPEN_UPDATE, true)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = context.getString(R.string.update_notif_title, info.tag)
        val summary = context.getString(R.string.update_notif_body, info.versionName)
        val preview = info.changelogFor(AppUpdater.defaultPreviewLanguage())
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(5)
            .joinToString("\n")
        val bigText = if (preview.isNotBlank()) "$summary\n\n$preview" else summary

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bonfire)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notif)
            prefs.edit().putString(KEY_LAST_TAG, info.tag).apply()
            AppLog.i("updater", "Notificacao de atualizacao disparada para ${info.tag}")
            true
        }.onFailure { e ->
            AppLog.w("updater", "Falha ao exibir notificacao de update: ${e.message}")
        }.getOrDefault(false)
    }

    fun cancelUpdateNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
