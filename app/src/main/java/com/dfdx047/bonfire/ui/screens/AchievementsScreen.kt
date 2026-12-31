// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.AchievementItem
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.ui.CompactNavLegend
import com.dfdx047.bonfire.ui.GamepadAction
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.NavHint
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class AchFilter { ALL, UNLOCKED, LOCKED }

@Composable
fun AchievementsScreen(
    vm: LauncherViewModel,
    initialGame: SoulsGame,
    onBack: () -> Unit,
) {
    var activeGame by remember(initialGame) {
        mutableStateOf(if (initialGame == SoulsGame.DS1_PC) SoulsGame.DS1 else initialGame)
    }
    var filter by remember { mutableStateOf(AchFilter.ALL) }
    var revealSecrets by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val catalog = vm.achievements[activeGame]
    val items = remember(catalog, filter) {
        val all = catalog?.items.orEmpty()
        when (filter) {
            AchFilter.ALL -> all
            AchFilter.UNLOCKED -> all.filter { it.unlocked }
            AchFilter.LOCKED -> all.filter { !it.unlocked }
        }
    }

    LaunchedEffect(Unit) {
        vm.refreshAchievements()
    }

    // Atalhos de controle na tela de Conquistas
    LaunchedEffect(vm.gamepadEvents) {
        val games = listOf(SoulsGame.DS1, SoulsGame.DS2, SoulsGame.DS3)
        vm.gamepadEvents.collect { action ->
            when (action) {
                GamepadAction.L1 -> {
                    val i = games.indexOf(activeGame).coerceAtLeast(0)
                    activeGame = games[(i - 1 + games.size) % games.size]
                }
                GamepadAction.R1 -> {
                    val i = games.indexOf(activeGame).coerceAtLeast(0)
                    activeGame = games[(i + 1) % games.size]
                }
                GamepadAction.X -> {
                    val vals = AchFilter.entries
                    filter = vals[(filter.ordinal + 1) % vals.size]
                }
                GamepadAction.Y -> revealSecrets = !revealSecrets
                GamepadAction.BACK -> onBack()
                else -> Unit
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cfg_back))
                }
                Icon(
                    Icons.Filled.EmojiEvents,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.ach_title),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = activeGame == SoulsGame.DS1,
                        onClick = { activeGame = SoulsGame.DS1 },
                        label = { Text("DS1", maxLines = 1) },
                    )
                    FilterChip(
                        selected = activeGame == SoulsGame.DS2,
                        onClick = { activeGame = SoulsGame.DS2 },
                        label = { Text("DS2", maxLines = 1) },
                    )
                    FilterChip(
                        selected = activeGame == SoulsGame.DS3,
                        onClick = { activeGame = SoulsGame.DS3 },
                        label = { Text("DS3", maxLines = 1) },
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
        },
        bottomBar = {
            if (vm.gamepadMode) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CompactNavLegend(
                        visible = true,
                        hints = listOf(
                            NavHint("LB/RB", stringResource(R.string.nav_hint_game)),
                            NavHint("X", stringResource(R.string.ach_hint_filter)),
                            NavHint("Y", stringResource(R.string.ach_hint_secrets)),
                            NavHint("B", stringResource(R.string.cfg_back)),
                        ),
                    )
                }
            }
        },
    ) { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .padding(horizontal = 14.dp),
        ) {
            Spacer(Modifier.height(8.dp))

            // Cartao de resumo de progresso + Gamerscore
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = activeGame.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val unlocked = catalog?.unlockedCount ?: 0
                            val total = catalog?.totalCount ?: 0
                            val pct = if (total > 0) (unlocked * 100) / total else 0
                            Text(
                                text = stringResource(R.string.ach_progress_fmt, unlocked, total, pct),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            val scoreUnit = if (activeGame.isPs4) "pts" else "G"
                            Text(
                                text = "${catalog?.earnedScore ?: 0} / ${catalog?.totalScore ?: 0} $scoreUnit",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val progress = if ((catalog?.totalCount ?: 0) > 0) {
                        (catalog!!.unlockedCount.toFloat() / catalog.totalCount.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Filtros + botao revelar conquistas secretas
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = filter == AchFilter.ALL,
                        onClick = { filter = AchFilter.ALL },
                        label = { Text(stringResource(R.string.ach_filter_all), maxLines = 1) },
                    )
                    FilterChip(
                        selected = filter == AchFilter.UNLOCKED,
                        onClick = { filter = AchFilter.UNLOCKED },
                        label = { Text(stringResource(R.string.ach_filter_unlocked), maxLines = 1) },
                    )
                    FilterChip(
                        selected = filter == AchFilter.LOCKED,
                        onClick = { filter = AchFilter.LOCKED },
                        label = { Text(stringResource(R.string.ach_filter_locked), maxLines = 1) },
                    )
                }
                IconButton(onClick = { revealSecrets = !revealSecrets }) {
                    Icon(
                        imageVector = if (revealSecrets) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        contentDescription = stringResource(R.string.ach_hint_secrets),
                        tint = if (revealSecrets) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            when {
                catalog == null || !catalog.gameImported -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.ach_not_imported, activeGame.displayName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.ach_empty_filter),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(items, key = { "${activeGame.id}_${it.id}" }) { item ->
                            AchievementRow(item = item, revealSecrets = revealSecrets, isPs4 = activeGame.isPs4)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberBitmap(file: File?): ImageBitmap? = remember(file?.absolutePath) {
    if (file == null || !file.isFile) return@remember null
    runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
}

@Composable
private fun AchievementRow(
    item: AchievementItem,
    revealSecrets: Boolean,
    isPs4: Boolean = false,
) {
    val showDetails = item.unlocked || !item.secret || revealSecrets
    val title = if (showDetails) item.label else stringResource(R.string.ach_secret_title)
    val desc = when {
        item.unlocked -> item.description.ifBlank { item.unachieved }
        showDetails -> item.unachieved.ifBlank { item.description }
        else -> stringResource(R.string.ach_secret_desc)
    }
    val iconBmp = rememberBitmap(item.iconFile)
    val grayFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.15f) })
    }

    val borderCol = if (item.unlocked) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (item.unlocked) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderCol, RoundedCornerShape(12.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        1.dp,
                        if (item.unlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(10.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (iconBmp != null && showDetails) {
                    Image(
                        bitmap = iconBmp,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        colorFilter = if (item.unlocked) null else grayFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(if (item.unlocked) 1f else 0.55f),
                    )
                } else {
                    Icon(
                        imageVector = if (item.unlocked) Icons.Filled.EmojiEvents else Icons.Filled.Lock,
                        contentDescription = null,
                        tint = if (item.unlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.unlocked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.secret && !item.unlocked) {
                        Text(
                            text = stringResource(R.string.ach_secret_badge),
                            fontSize = 9.5.sp,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (desc.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.unlocked && item.unlockedAtEpochMs > 0L) {
                    val dateText = remember(item.unlockedAtEpochMs) {
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(Date(item.unlockedAtEpochMs))
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.ach_unlocked_at, dateText),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (item.unlocked) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ) {
                Text(
                    text = if (isPs4) "${item.gamerscore} pts" else "${item.gamerscore}G",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (item.unlocked) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
