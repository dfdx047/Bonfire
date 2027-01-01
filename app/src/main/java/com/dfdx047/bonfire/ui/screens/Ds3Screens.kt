// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.ds3.Ds3Config
import com.dfdx047.bonfire.ds3.Ds3Device
import com.dfdx047.bonfire.ds3.Ds3Heat
import com.dfdx047.bonfire.ds3.Ds3Overlay
import com.dfdx047.bonfire.ds3.Ds3PkgExtractor
import com.dfdx047.bonfire.ds3.Ds3Profile
import com.dfdx047.bonfire.ds3.Ds3Runtime
import com.dfdx047.bonfire.ds3.Ds3Trophies
import com.dfdx047.bonfire.ui.Ds3Entry
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.components.ButtonRow
import com.dfdx047.bonfire.ui.components.Level
import com.dfdx047.bonfire.ui.components.SectionCard
import com.dfdx047.bonfire.ui.components.SettingDropdown
import com.dfdx047.bonfire.ui.components.SettingSegmented
import com.dfdx047.bonfire.ui.components.SettingSlider
import com.dfdx047.bonfire.ui.components.SettingSwitch
import com.dfdx047.bonfire.ui.components.StatusLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Textos do DS3 em portugues e ingles (espanhol cai no ingles). */
@Composable
internal fun tr(pt: String, en: String): String =
    if (LocalConfiguration.current.locales[0].language == "pt") pt else en

/** Caminho de arquivo de uma pasta escolhida no seletor do Android (armazenamento interno ou cartao). */
internal fun treeUriToPath(uri: Uri): String? {
    val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val volume = id.substringBefore(':')
    val rest = id.substringAfter(':', "")
    val root = if (volume.equals("primary", true)) Environment.getExternalStorageDirectory().path else "/storage/$volume"
    return if (rest.isEmpty()) root else "$root/$rest"
}

// ====================================================================== Jogos > Dark Souls III

/** A atualizacao instalada ao lado do jogo: ligar, desligar e remover. */
@Composable
private fun UpdateRow(update: Ds3Overlay.Update?, c: Ds3Config, enabled: Boolean, onToggle: (Boolean) -> Unit, onRemove: () -> Unit) {
    if (update == null) {
        StatusLine(tr("Atualização 1.03: não instalada (opcional). Instale o .PKG dela pelo mesmo botão.", "Update 1.03: not installed (optional). Install its .PKG with the same button."), Level.INFO)
        return
    }
    var asking by remember { mutableStateOf(false) }
    SettingSwitch(
        title = tr("Usar a atualização ", "Use update ") + update.version.trimStart('0'),
        subtitle = tr("Desligada, o jogo roda na versão do dump. Os saves são os mesmos; um save feito na 1.03 pode não abrir na 1.00.", "When off, the game runs at the dump's version. Saves are shared; a save made on 1.03 may not open on 1.00."),
        checked = c.useUpdate, enabled = enabled, onChange = onToggle,
    )
    OutlinedButton(onClick = { asking = true }, enabled = enabled) { Text(tr("Remover atualização", "Remove update")) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Remover a atualização?", "Remove the update?")) },
        text = { Text(tr("Apaga a pasta ", "Deletes the folder ") + update.dir.path + tr(". O jogo base e os saves não são tocados.", ". The base game and the saves are not touched.")) },
        confirmButton = { TextButton(onClick = { asking = false; onRemove() }) { Text(tr("Remover", "Remove")) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("Cancelar", "Cancel")) } },
    )
}

@Composable
fun Ds3GamesScreen(vm: LauncherViewModel) {
    val ctx = LocalContext.current
    val c = vm.ds3Config
    val job = vm.ds3Job // vive no ViewModel: trocar de aba nao interrompe uma instalacao
    val busy = job.kind
    val dev = remember { Ds3Device.get() }
    var pathText by remember(c.gameDir) { mutableStateOf(c.gameDir) }
    var refresh by remember { mutableStateOf(0) }
    var check by remember { mutableStateOf<Ds3Runtime.GameCheck?>(null) }
    var aot by remember { mutableStateOf<Ds3Runtime.AotState?>(null) }
    var update by remember { mutableStateOf<Ds3Overlay.Update?>(null) }
    var storageOk by remember { mutableStateOf(Environment.isExternalStorageManager()) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                storageOk = Environment.isExternalStorageManager()
                refresh++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(c.gameDir, c.useUpdate, refresh, job.version) {
        withContext(Dispatchers.IO) {
            val chk = Ds3Runtime.checkGame(c.gameDir)
            val st = Ds3Runtime.aotState(ctx, computeHash = true)
            val up = Ds3Overlay.installedUpdate(c.gameDir)
            withContext(Dispatchers.Main) { check = chk; aot = st; update = up; storageOk = Environment.isExternalStorageManager() }
        }
    }

    fun setDir(p: String) {
        vm.updateDs3 { it.copy(gameDir = Ds3Runtime.findGameDir(p)) }
        vm.refreshInstalls()
    }

    val isPt = tr("pt", "en") == "pt"
    fun loc(pt: String, en: String): String = if (isPt) pt else en

    val versions = Ds3Runtime.AOT_VERSIONS.joinToString(" e ".takeIf { isPt } ?: " and ") { it.trimStart('0') }
    val appCtx = ctx.applicationContext // o trabalho pode durar mais que esta tela

    /** Refaz a imagem do eboot.bin que vai rodar (jogo base ou atualizacao) e confere com o codigo nativo. Fora da tela. */
    fun prepareNow(cfg: Ds3Config): Pair<Boolean, String> {
        Ds3Runtime.ensureFiles(appCtx)
        val run = runCatching { Ds3Overlay.resolve(appCtx, cfg) }.getOrElse { return false to (it.message ?: "$it") }
        val done = Ds3Runtime.prepare(appCtx, run.dir)
        File(Ds3Runtime.dataDir(appCtx), "boot-linked.fnv").delete()
        return done
    }

    fun extractPkgFile(pkgFile: File) {
        if (busy != null) return
        if (!storageOk) {
            job.note = loc(
                "Conceda primeiro 'Acesso a todos os arquivos' antes de extrair o .PKG.",
                "Grant 'All files access' first before extracting the .PKG.",
            ) to Level.WARN
            return
        }
        job.cancel.set(false)
        job.status = loc("Preparando extração de ", "Preparing extraction of ") + pkgFile.name
        vm.runDs3Job("pkg") {
            val info = runCatching { Ds3PkgExtractor.inspectPkg(pkgFile) }.getOrNull()
            val fit = if (info == null || Ds3Runtime.installedAotIn(Ds3Runtime.aotDir(appCtx)) != null) Ds3PkgExtractor.VersionFit.OK
            else Ds3PkgExtractor.versionFit(info.category, info.appVer)
            if (fit != Ds3PkgExtractor.VersionFit.OK) {
                withContext(Dispatchers.Main) {
                    job.note = if (fit == Ds3PkgExtractor.VersionFit.UPDATE) loc(
                        "Este .PKG é a atualização ${info?.appVer ?: "?"}. O Bonfire roda as versões $versions. Nada foi extraído.",
                        "This .PKG is update ${info?.appVer ?: "?"}. Bonfire runs versions $versions. Nothing was extracted.",
                    ) to Level.ERROR else loc(
                        "Este .PKG é da versão ${info?.appVer}. O Bonfire roda as versões $versions. Nada foi extraído.",
                        "This .PKG is version ${info?.appVer}. Bonfire runs versions $versions. Nothing was extracted.",
                    ) to Level.ERROR
                }
                return@runDs3Job
            }
            val res = Ds3PkgExtractor.extractPkg(
                ctx = appCtx,
                pkgFile = pkgFile,
                existingGameDir = vm.ds3Config.gameDir,
                onProgress = { u ->
                    val frac = u.fraction
                    vm.postDs3Progress(
                        if (u.bytesTotal > 0L) {
                            val pct = ((frac ?: 0f) * 100f).toInt()
                            "${u.phase} ${Ds3PkgExtractor.formatSize(u.bytesDone)} / ${Ds3PkgExtractor.formatSize(u.bytesTotal)} ($pct%)"
                        } else {
                            u.phase
                        },
                        frac,
                    )
                },
                isCancelled = { job.cancel.get() },
            )
            val dir = res.gameDir
            if (!res.ok || dir == null) {
                withContext(Dispatchers.Main) { job.note = (res.error ?: loc("Falha ao extrair .PKG", "Failed to extract .PKG")) to Level.ERROR }
                return@runDs3Job
            }
            val found = Ds3Runtime.findGameDir(dir.path)
            val cfg = withContext(Dispatchers.Main) {
                job.status = loc("Montando imagem do jogo (bb-prepare)...", "Preparing game image (bb-prepare)...")
                job.progress = null
                vm.updateDs3 { it.copy(gameDir = found, useUpdate = it.useUpdate || res.info?.isUpdate == true) }
                vm.ds3Config
            }
            val (prepared, why) = prepareNow(cfg)
            runCatching { Ds3Trophies.ensureIconsExtracted(dir.path) }
            withContext(Dispatchers.Main) {
                val verTxt = res.info?.appVer?.let { " v$it" } ?: ""
                val where = "${res.info?.titleId ?: "DS3"}$verTxt (${dir.path.substringAfter("/0/")})"
                job.note = if (prepared) loc("Instalado: ", "Installed: ") + where to Level.OK
                else loc("Os arquivos foram extraídos ($where), mas a imagem do jogo falhou: ", "The files were extracted ($where), but the game image failed: ") + why to Level.ERROR
            }
        }
    }

    fun runPrepare() {
        val cfg = vm.ds3Config // o arquivo no disco ainda pode ser o de antes desta mudanca
        vm.runDs3Job("prep") {
            val (ok, out) = prepareNow(cfg)
            val st = Ds3Runtime.aotState(appCtx, computeHash = true)
            withContext(Dispatchers.Main) {
                job.note = if (ok) st.note to (if (st.match == Ds3Runtime.AotMatch.MATCH) Level.OK else Level.WARN) else out to Level.ERROR
            }
        }
    }

    val pickPkg = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val path = Ds3PkgExtractor.docUriToPath(uri)
        if (path != null && File(path).isFile) {
            extractPkgFile(File(path))
        } else {
            job.note = loc(
                "Não foi possível localizar o caminho real do .PKG. Coloque o arquivo em Download/ ou DS3/ e use o botão abaixo.",
                "Could not resolve real path for the .PKG. Place the file in Download/ or DS3/ and use the button below.",
            ) to Level.WARN
        }
    }

    val pickGame = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(::treeUriToPath)?.let { setDir(it) }
    }

    fun importFrom(dir: File) {
        vm.runDs3Job("aot") {
            val info = Ds3Runtime.importAot(appCtx, dir) { p -> vm.postDs3Progress(null, p) }
            // a copia confere com o json, mas o json pode ser de outro eboot.bin: diz isso ja no resultado da importacao
            val st = Ds3Runtime.aotState(appCtx, computeHash = true)
            withContext(Dispatchers.Main) {
                job.note = if (st.match == Ds3Runtime.AotMatch.MISMATCH) loc("libbbaot.so importado, mas não serve para este jogo: ", "libbbaot.so imported, but it does not fit this game: ") + st.note to Level.ERROR
                else loc("libbbaot.so importado (imagem ", "libbbaot.so imported (image ") + "${info.imageHash})" to Level.OK
            }
        }
    }
    val pickAot = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(::treeUriToPath)?.let { importFrom(File(it)) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard("Dark Souls III", Icons.Filled.Album, subtitle = tr(
            "PS4 (CUSA07439, Fire Fades Edition) pelo runtime do DS3 Recomp (GPL-3.0), dentro do Bonfire.",
            "PS4 (CUSA07439, Fire Fades Edition) through the DS3 Recomp runtime (GPL-3.0), inside Bonfire.",
        )) {
            StatusLine(
                if (Ds3Runtime.runtimePresent(ctx)) tr("Runtime incluído neste APK", "Runtime included in this APK")
                else tr("Este APK não traz o runtime do DS3 (compile com -Pds.buildDs3=true)", "This APK has no DS3 runtime (build with -Pds.buildDs3=true)"),
                if (Ds3Runtime.runtimePresent(ctx)) Level.OK else Level.ERROR,
            )
            StatusLine("GPU: ${dev.name} · ${tr("perfil recomendado", "recommended profile")}: ${profileName(Ds3Profile.forDevice(dev))}", Level.INFO)
            if (Ds3Runtime.maliLayer(ctx) != null) StatusLine(tr("Camada Mali do Bonfire incluída", "Bonfire Mali layer included"), Level.INFO)
            if (Ds3PkgExtractor.isToolPresent(ctx)) StatusLine(tr("Extrator de .PKG PS4 + AOT embutidos", "PS4 .PKG extractor + AOT bundled"), Level.OK)
        }

        SectionCard(tr("Versão que você precisa", "Version you need"), Icons.Filled.Info, subtitle = tr(
            "O Bonfire não traz os jogos. Use a sua própria cópia, exatamente desta versão.",
            "Bonfire does not include the games. Use your own copy, of exactly this version.",
        )) {
            Text(
                tr(
                    "Dark Souls III: The Fire Fades Edition de PS4, edição europeia, código CUSA07439, versão 1.00.",
                    "Dark Souls III: The Fire Fades Edition for PS4, European edition, code CUSA07439, version 1.00.",
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                tr(
                    "A atualização 1.03 do mesmo código é opcional. Aceita .PKG (fPKG) ou pasta já extraída. Outras edições, como CUSA03388 e CUSA03365, não foram testadas e podem não abrir.",
                    "Update 1.03 for the same code is optional. Takes a .PKG (fPKG) or an extracted folder. Other editions, such as CUSA03388 and CUSA03365, are untested and may not start.",
                ),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard(tr("1. Jogo (arquivo .PKG ou pasta)", "1. Game (.PKG file or folder)"), Icons.Filled.Album, subtitle = tr(
            "Selecione o .PKG do Dark Souls III (PS4 fPKG: jogo base, atualização 1.03 ou DLC) para extrair direto no Bonfire, ou escolha uma pasta já extraída (com eboot.bin, sce_sys/ e dvdroot_ps4/). A atualização fica ao lado do jogo, sem mudar os arquivos dele.",
            "Select the Dark Souls III .PKG (PS4 fPKG: base game, update 1.03 or DLC) to extract directly inside Bonfire, or choose an already extracted folder (with eboot.bin, sce_sys/ and dvdroot_ps4/). The update sits next to the game and does not change its files.",
        )) {
            if (!storageOk) {
                StatusLine(tr("Falta a permissão de acesso a todos os arquivos.", "All-files access permission is missing."), Level.WARN)
                Button(onClick = {
                    val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                    runCatching { ctx.startActivity(i) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }) { Text(tr("Conceder acesso", "Grant access")) }
            }
            ButtonRow {
                Button(
                    onClick = { pickPkg.launch(arrayOf("*/*")) },
                    enabled = busy == null && Ds3PkgExtractor.isToolPresent(ctx),
                ) { Text(tr("Instalar de .PKG", "Install from .PKG")) }
                OutlinedButton(onClick = { pickGame.launch(null) }, enabled = busy == null) { Text(tr("Escolher pasta", "Choose folder")) }
            }
            val foundPkgs by produceState(emptyList<File>(), refresh, storageOk, job.version) {
                value = withContext(Dispatchers.IO) { if (storageOk) Ds3PkgExtractor.pkgCandidates() else emptyList() }
            }
            for (pkg in foundPkgs) {
                OutlinedButton(
                    onClick = { extractPkgFile(pkg) },
                    enabled = busy == null && Ds3PkgExtractor.isToolPresent(ctx),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        tr("Instalar ", "Install ") + "${pkg.name} (${Ds3PkgExtractor.formatSize(pkg.length())})",
                        maxLines = 1,
                    )
                }
            }
            if (busy == "pkg") {
                job.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val pp = job.progress
                if (pp != null) LinearProgressIndicator(progress = { pp }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = { job.cancel.set(true) }) { Text(tr("Cancelar extração", "Cancel extraction")) }
            }
            job.note?.let { StatusLine(it.first, it.second) }
            OutlinedTextField(
                value = pathText, onValueChange = { pathText = it }, singleLine = true,
                label = { Text(tr("Caminho da pasta", "Folder path")) }, modifier = Modifier.fillMaxWidth(),
            )
            ButtonRow {
                OutlinedButton(onClick = { setDir(pathText) }, enabled = busy == null) { Text(tr("Usar caminho", "Use path")) }
                val guess = remember(storageOk, refresh) {
                    listOf("DS3/CUSA07439", "DS3/CUSA03388", "DS3/CUSA03365", "DS3").map { File(Environment.getExternalStorageDirectory(), it) }
                        .firstOrNull { File(it, "eboot.bin").isFile }
                }
                if (guess != null && guess.path != c.gameDir) OutlinedButton(onClick = { setDir(guess.path) }, enabled = busy == null) { Text(guess.path.substringAfter("/0/")) }
            }
            check?.let { chk ->
                val txt = when {
                    c.gameDir.isBlank() -> tr("Nenhuma pasta escolhida", "No folder chosen")
                    chk.ok && chk.problem == null -> tr("Jogo encontrado", "Game found") + " · ${chk.titleId ?: "?"} ${chk.version ?: ""}"
                    chk.ok -> "${chk.titleId ?: "?"}: ${chk.problem}"
                    else -> chk.problem ?: "?"
                }
                StatusLine(txt, if (chk.ok && chk.problem == null) Level.OK else if (chk.ok) Level.WARN else Level.ERROR)
                if (chk.ok && chk.titleId != null && chk.titleId != com.dfdx047.bonfire.data.SoulsGame.DS3.titleIdHex) {
                    StatusLine(tr(
                        "O Bonfire foi feito para o CUSA07439 (europeu). Esta cópia é ${chk.titleId}: não foi testada e pode não abrir.",
                        "Bonfire was made for CUSA07439 (European). This copy is ${chk.titleId}: it is untested and may not start.",
                    ), Level.WARN)
                }
                if (chk.ok && chk.version != null && aot?.match == Ds3Runtime.AotMatch.MISSING) {
                    StatusLine(tr(
                        "Este dump é da versão ${chk.version}. O Bonfire roda as versões $versions.",
                        "This dump is version ${chk.version}. Bonfire runs versions $versions.",
                    ), Level.ERROR)
                }
                if (chk.ok) UpdateRow(update, c, busy == null, { on ->
                    vm.updateDs3 { it.copy(useUpdate = on) }
                    runPrepare()
                }) {
                    val cfg = vm.ds3Config
                    vm.runDs3Job("prep") {
                        val gone = Ds3Overlay.removeUpdate(cfg.gameDir)
                        prepareNow(cfg)
                        withContext(Dispatchers.Main) {
                            job.note = if (gone) loc("Atualização removida. O jogo voltou à versão do dump.", "Update removed. The game is back to the dump's version.") to Level.OK
                            else loc("Não foi possível apagar toda a pasta da atualização.", "Could not delete the whole update folder.") to Level.ERROR
                        }
                    }
                }
                if (chk.ok && chk.problem == null) {
                    val dlcs = buildList {
                        if (chk.hasDlc1) add("Ashes of Ariandel")
                        if (chk.hasDlc2) add("The Ringed City")
                    }
                    val dlcTxt = if (dlcs.isNotEmpty()) {
                        tr("DLCs detectadas: ", "DLCs detected: ") + dlcs.joinToString(" + ")
                    } else {
                        tr("DLCs não detectadas neste dump (jogo base)", "No DLCs detected in this dump (base game)")
                    }
                    StatusLine(dlcTxt, if (dlcs.isNotEmpty()) Level.OK else Level.INFO)
                }
            }
        }

        SectionCard(tr("2. Código nativo (libbbaot.so)", "2. Native code (libbbaot.so)"), Icons.Filled.Memory, subtitle = tr(
            "Já vem no Bonfire para as versões $versions, sem importar nada. Use o botão abaixo só para trocar por um libbbaot.so feito por você.",
            "Already in Bonfire for versions $versions, nothing to import. Use the button below only to swap in a libbbaot.so you built.",
        )) {
            aot?.let { st ->
                val lvl = when (st.match) {
                    Ds3Runtime.AotMatch.MATCH -> Level.OK
                    Ds3Runtime.AotMatch.UNKNOWN -> Level.INFO
                    Ds3Runtime.AotMatch.MISMATCH -> Level.ERROR
                    Ds3Runtime.AotMatch.MISSING -> Level.WARN
                }
                StatusLine(st.note, lvl)
                st.info?.let { Text("image ${it.imageHash} · ${it.gameId ?: "?"} ${it.gameVersion ?: ""} · ${(it.soSize shr 20)} MB · ${it.tool ?: ""}", style = MaterialTheme.typography.bodySmall) }
            }
            var usingBundled by remember { mutableStateOf(true) }
            val found by produceState(emptyList<File>(), c.gameDir, c.useUpdate, refresh, job.version) {
                value = withContext(Dispatchers.IO) {
                    val bundled = Ds3Runtime.isUsingBundledAot(ctx, Ds3Overlay.gameVersion(c))
                    withContext(Dispatchers.Main) { usingBundled = bundled }
                    if (bundled) emptyList() else Ds3Runtime.aotCandidates(c.gameDir)
                }
            }
            for (dir in found) {
                Button(onClick = { importFrom(dir) }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Importar de ", "Import from ") + dir.path.removePrefix(Environment.getExternalStorageDirectory().path + "/"), maxLines = 1)
                }
            }
            ButtonRow {
                OutlinedButton(onClick = { pickAot.launch(null) }, enabled = busy == null) {
                    Text(if (usingBundled) tr("Substituir AOT (opcional)", "Override AOT (optional)") else tr("Importar de uma pasta", "Import from a folder"))
                }
                OutlinedButton(enabled = busy == null && check?.ok == true, onClick = { runPrepare() }) { Text(tr("Preparar e validar", "Prepare and verify")) }
            }
            if (busy == "aot" || busy == "prep") {
                Text(if (busy == "aot") tr("Copiando e conferindo SHA-256...", "Copying and checking SHA-256...") else tr("Montando a imagem do jogo (bb-prepare)...", "Building the game image (bb-prepare)..."), style = MaterialTheme.typography.bodySmall)
                val p = job.progress
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        SectionCard(tr("Idioma", "Language"), Icons.Filled.Translate, subtitle = tr(
            "Vale na próxima vez que o jogo abrir.", "Applies the next time the game opens.",
        )) {
            SettingDropdown(tr("Idioma do jogo", "Game language"), Ds3Config.LANGUAGES, vm.ds3Config.language) { v -> vm.updateDs3 { it.copy(language = v) } }
            if (vm.ds3Config.usesBundledTranslation()) StatusLine(tr(
                "Este dump não traz português: o Bonfire usa uma tradução própria, sem alterar os arquivos do jogo.",
                "This dump has no Portuguese: Bonfire uses its own translation and leaves the game files untouched.",
            ), Level.INFO)
        }

        SectionCard(tr("Saves", "Saves"), Icons.Filled.Album, subtitle = tr(
            "Os saves do DS3 ficam em ${Ds3Runtime.savesDir().path} e podem ser exportados, importados e copiados para uma pasta sua em Mais > Saves.",
            "DS3 saves live in ${Ds3Runtime.savesDir().path} and can be exported, imported and copied to a folder of yours in More > Saves.",
        )) {
            if (Ds3Entry.isInstalled(ctx)) {
                OutlinedButton(onClick = { Ds3Entry.launch(ctx) }) { Text(tr("Abrir o app DS3 Recomp", "Open the DS3 Recomp app")) }
            }
        }
    }
}

// ====================================================================== Graficos > Dark Souls III

internal fun profileName(p: Ds3Profile): String = when (p) {
    Ds3Profile.A8_1080P60 -> "Adreno 8xx · 1080p60"
    Ds3Profile.HIGH -> "Alto (720p)"
    Ds3Profile.MEDIUM -> "Médio (540p)"
    Ds3Profile.LOW -> "Baixo (360p)"
    Ds3Profile.ENTRY -> "Adreno 610/618/619"
    Ds3Profile.MALI_LOW -> "Mali · baixo"
}

@Composable
fun Ds3SettingsScreen(vm: LauncherViewModel) {
    val c = vm.ds3Config
    val dev = remember { Ds3Device.get() }
    val recommended = remember { Ds3Profile.forDevice(dev) }
    fun set(t: (Ds3Config) -> Ds3Config) = vm.updateDs3 { t(it).copy(profile = "custom") }
    val autoTxt = tr("Auto", "Auto")
    val onOffAuto = listOf("auto" to autoTxt, "1" to tr("Ligado", "On"), "0" to tr("Desligado", "Off"))
    val ctx = LocalContext.current
    val modesHz = remember { Ds3Heat.displayModesHz(ctx) }
    val fpsChoices = Ds3Heat.fpsChoices(modesHz, c.fpsLimit)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(tr("Perfil gráfico", "Graphics profile"), Icons.Filled.AutoAwesome, subtitle = tr(
            "Recomendado para ${dev.name}: ${profileName(recommended)}. Um perfil reescreve as opções abaixo; mudar qualquer uma vira \"personalizado\".",
            "Recommended for ${dev.name}: ${profileName(recommended)}. A profile rewrites the options below; changing any of them makes it \"custom\".",
        )) {
            SettingSegmented(
                title = tr("Perfil", "Profile"),
                options = Ds3Profile.entries.map { it.id to profileName(it) } + ("custom" to tr("Personalizado", "Custom")),
                selected = c.profile,
                onSelect = { id -> Ds3Profile.byId(id)?.let { p -> vm.updateDs3 { p.apply(it) } } },
            )
            StatusLine(tr("Em vigor", "In effect") + ": ${c.sceneInEffect(dev)} → 1920x1080 · ${c.upscalerInEffect(dev)} · preset ${c.presetInEffect(dev)} · ${if (c.fpsLimit == 0) "∞" else c.fpsLimit} FPS", Level.INFO)
        }

        SectionCard(tr("Imagem e FPS", "Image and FPS"), Icons.Filled.Wallpaper) {
            SettingDropdown(tr("Resolução da cena", "Scene resolution"), listOf(
                "auto" to autoTxt, "640x360" to "640x360", "960x540" to "960x540", "1280x720" to "1280x720", "native" to tr("Nativa (1920x1080)", "Native (1920x1080)"),
            ), c.scene, subtitle = tr(
                "Tamanho em que o jogo desenha o mundo. Menor = mais FPS; o upscaler leva à saída. Reiniciar para aplicar.",
                "Size the game draws the world at. Smaller = more FPS; the upscaler takes it to the output. Restart to apply.",
            )) { v -> set { it.copy(scene = v) } }
            StatusLine(tr(
                "Saída: 1920x1080, a resolução do próprio jogo (quadro final e interface); a tela escala. Para mais nitidez, suba a cena (1280x720 ou Nativa).",
                "Output: 1920x1080, the game's own resolution (final frame and UI); the screen scales it. For more detail, raise the scene (1280x720 or Native).",
            ), Level.INFO)
            SettingDropdown(tr("Upscaler", "Upscaler"), listOf(
                "auto" to autoTxt, "off" to tr("Desligado (linear)", "Off (linear)"), "sharpen" to "Sharpen (RCAS)",
                "spatial" to "FSR 1 (spatial)", "temporal" to "GSR 2 (temporal)",
            ), c.upscaler, subtitle = tr("Ao vivo (Auto ⇄ fixo: reiniciar)", "Live (Auto ⇄ fixed: restart)")) { v -> set { it.copy(upscaler = v) } }
            SettingDropdown(tr("Resolução do GSR 2", "GSR 2 resolution"), listOf(
                "auto" to autoTxt, "full" to tr("Cheia", "Full"), "fast" to "Fast (720p)", "fastest" to "Fastest (540p)",
            ), c.gsr2Res, subtitle = tr("Reiniciar para aplicar", "Restart to apply")) { v -> set { it.copy(gsr2Res = v) } }
            SettingSlider(tr("Nitidez", "Sharpness"), c.sharpness, 0f..1f, steps = 19, label = { String.format(Locale.ROOT, "%.2f", it) }) { v -> set { it.copy(sharpness = v) } }
            SettingSegmented(tr("Limite de FPS", "FPS limit"), fpsChoices.map { it to if (it == 0) "∞" else "$it" }, c.fpsLimit,
                subtitle = tr("Se o aparelho esquentar, o limite desce em degraus até 30 e volta quando esfriar.", "If the device gets hot, the limit steps down to 30 and comes back once it cools.")) { v -> set { it.copy(fpsLimit = v) } }
            SettingSegmented(tr("Destravar FPS (acima de 30)", "Unlock FPS (above 30)"), onOffAuto, c.fpsUnlock,
                subtitle = tr("Necessário para 60 FPS. Reiniciar para aplicar.", "Needed for 60 FPS. Restart to apply.")) { v -> set { it.copy(fpsUnlock = v) } }
            SettingSegmented(tr("Preset do runtime", "Runtime preset"), listOf("auto" to autoTxt, "low" to "Low", "medium" to "Medium", "high" to "High"), c.perfPreset) { v -> set { it.copy(perfPreset = v) } }
            SettingSwitch(tr("Preencher a tela", "Fill the screen"), tr("Câmera na proporção da tela (sem barras)", "Camera at the screen's ratio (no bars)"), c.fillScreen) { v -> set { it.copy(fillScreen = v) } }
            if (!c.fillScreen) SettingDropdown(tr("Proporção", "Aspect ratio"), listOf("auto" to autoTxt, "16:9" to "16:9", "16:10" to "16:10", "4:3" to "4:3", "21:9" to "21:9"), c.aspect) { v -> set { it.copy(aspect = v) } }
            SettingSwitch("VSync", tr("Cada quadro fica um refresh na tela (mais latência)", "Each frame stays one refresh (more latency)"), c.vsync) { v -> set { it.copy(vsync = v) } }
        }

        SectionCard(tr("Geometria e LOD", "Geometry and LOD"), Icons.Filled.Terrain) {
            SettingSegmented(tr("LOD gerado (simplificação de malhas)", "Generated LOD (mesh simplification)"), listOf(
                Ds3Config.LOD_GEN_AUTO to autoTxt, 0 to tr("Desligado", "Off"), 3 to tr("Ligado", "On"),
            ), if (c.lodGen > 0) 3 else c.lodGen) { v -> set { it.copy(lodGen = v) } }
            if (c.lodGen > 0) {
                SettingSlider(tr("Erro do LOD (px)", "LOD error (px)"), c.lodGenPx, 0.25f..4f, steps = 14, label = { String.format(Locale.ROOT, "%.2f px", it) }) { v -> set { it.copy(lodGenPx = (v * 4).toInt() / 4f) } }
                SettingSwitch(tr("LOD também nos personagens", "LOD on characters too"), null, c.lodGenChars) { v -> set { it.copy(lodGenChars = v) } }
                SettingDropdown(tr("Memória do LOD", "LOD memory"), listOf("auto" to autoTxt, "16" to "16 MB", "32" to "32 MB", "64" to "64 MB", "128" to "128 MB", "256" to "256 MB"), c.lodGenMb) { v -> set { it.copy(lodGenMb = v) } }
                SettingSegmented(tr("LOD cull", "LOD cull"), onOffAuto, c.lodCull) { v -> set { it.copy(lodCull = v) } }
            }
            SettingSegmented("Cluster cull", onOffAuto, c.clusterCull, subtitle = tr("Reiniciar para aplicar", "Restart to apply")) { v -> set { it.copy(clusterCull = v) } }
            SettingSegmented(tr("Cluster cull extra", "Extra cluster cull"), onOffAuto, c.clusterCullMore, subtitle = tr("Auto: ligado no Adreno 8xx", "Auto: on on Adreno 8xx")) { v -> set { it.copy(clusterCullMore = v) } }
            SettingSegmented("Copy-dest image", onOffAuto, c.copyDest, subtitle = tr("Auto: ligado no Adreno 8xx (−1 ms de GPU)", "Auto: on on Adreno 8xx (−1 ms GPU)")) { v -> set { it.copy(copyDest = v) } }
            SettingSegmented(tr("Vegetação", "Foliage"), listOf("auto" to autoTxt, "full" to tr("Cheia", "Full"), "reduced" to tr("Reduzida", "Reduced"), "off" to tr("Sem", "Off")), c.foliage) { v -> set { it.copy(foliage = v) } }
            SettingSegmented(tr("Detalhe dos modelos", "Model detail"), listOf(0 to tr("Alto", "High"), 2 to tr("Baixo", "Low"), 3 to tr("Mínimo", "Minimum")), c.modelLod) { v -> set { it.copy(modelLod = v) } }
        }

        SectionCard(tr("Qualidade (níveis do jogo)", "Quality (the game's levels)"), Icons.Filled.Tune, subtitle = tr("Todos ao vivo", "All live")) {
            val lv = listOf(0 to tr("Off", "Off"), 1 to tr("Baixo", "Low"), 2 to tr("Médio", "Med"), 3 to tr("Alto", "High"), 4 to tr("Máx", "Max"))
            val rows = listOf(
                Ds3Config.Q_SSAO to "SSAO", Ds3Config.Q_REFLECTION to tr("Reflexos", "Reflections"), Ds3Config.Q_SHADOW to tr("Sombras", "Shadows"),
                Ds3Config.Q_DOF to tr("Profundidade de campo", "Depth of field"), 4 to "Motion blur", Ds3Config.Q_LIGHTING to tr("Iluminação", "Lighting"),
                Ds3Config.Q_EFFECT to tr("Efeitos", "Effects"), Ds3Config.Q_WATER to tr("Água", "Water"), Ds3Config.Q_SHADER to "Shaders",
                8 to "Decals", 0 to tr("Filtro de textura", "Texture filter"),
            )
            for ((idx, name) in rows) SettingSegmented(name, lv, c.q(idx)) { v -> vm.updateDs3 { it.withQuality(idx, v) } }
            SettingSegmented(tr("Antisserrilhado", "Anti-aliasing"), listOf("game" to tr("Do jogo", "Game"), "fxaa" to "FXAA", "off" to tr("Desligado", "Off")), c.aaMode) { v -> vm.updateDs3 { it.withAaMode(v) } }
            SettingSwitch("Motion blur", null, c.motionBlur) { v -> set { it.copy(motionBlur = v) } }
            SettingSwitch(tr("Blur de objetos", "Object blur"), null, c.objectBlur) { v -> set { it.copy(objectBlur = v) } }
            SettingSegmented(tr("Temporal: objetos nítidos", "Temporal: sharp moving objects"), onOffAuto, c.dynmask, subtitle = tr("Reiniciar para aplicar", "Restart to apply")) { v -> set { it.copy(dynmask = v) } }
        }

        SectionCard(tr("Sistema", "System"), Icons.Filled.Speed, subtitle = tr("Reiniciar para aplicar", "Restart to apply")) {
            SettingDropdown(tr("Perfil de memória", "Memory profile"), listOf("auto" to autoTxt, "low" to "Low", "standard" to "Standard", "high" to "High"), c.memoryProfile) { v -> set { it.copy(memoryProfile = v) } }
            SettingSegmented(tr("Ajuste de CPU", "CPU tuning"), onOffAuto, c.cpuTuning) { v -> set { it.copy(cpuTuning = v) } }
            SettingSegmented("Cap lean", onOffAuto, c.capLean) { v -> set { it.copy(capLean = v) } }
            SettingDropdown(tr("Qualidade de textura", "Texture quality"), listOf("auto" to autoTxt, "full" to tr("Cheia", "Full"), "half" to tr("Metade", "Half"), "quarter" to tr("Um quarto", "Quarter")), c.textureQuality) { v -> set { it.copy(textureQuality = v) } }
            SettingSegmented("Turnip sysmem", listOf("auto" to autoTxt, "on" to tr("Ligado", "On"), "off" to tr("Desligado", "Off")), c.turnipSysmem,
                subtitle = tr("Auto: ligado no Adreno 8xx e 650/660/710/720/722", "Auto: on on Adreno 8xx and 650/660/710/720/722")) { v -> set { it.copy(turnipSysmem = v) } }
            val imported = remember { com.dfdx047.bonfire.drivers.DriverRepository.activeDriverInfo() }
            val drivers = buildList {
                add("auto" to autoTxt); add("system" to tr("Do sistema", "System"))
                imported?.let { add(Ds3Runtime.IMPORTED_DRIVER to tr("Importado: ${it.name}", "Imported: ${it.name}")) }
                add(Ds3Runtime.GEN8.id to Ds3Runtime.GEN8.label); add(Ds3Runtime.R3.id to Ds3Runtime.R3.label)
                if (Ds3Runtime.maliLayer(LocalContext.current) != null) add("mali_layer" to tr("Camada Mali do Bonfire", "Bonfire Mali layer"))
            }
            SettingDropdown(tr("Driver Vulkan", "Vulkan driver"), drivers, c.driver, subtitle = tr(
                "Auto: o driver ativo na aba Drivers; sem nenhum, o que o Bonfire recomenda para esta GPU.",
                "Auto: the driver active in the Drivers tab; without one, what Bonfire recommends for this GPU.",
            )) { v -> set { it.copy(driver = v) } }
            SettingDropdown(tr("Idioma do jogo", "Game language"), Ds3Config.LANGUAGES, c.language) { v -> set { it.copy(language = v) } }
            SettingSegmented(tr("Velocidade do jogo", "Game speed"), listOf("realtime" to tr("Tempo real", "Real time"), "fixed" to tr("Fixa (1/30 s)", "Fixed (1/30 s)")), c.gameSpeed) { v -> set { it.copy(gameSpeed = v) } }
            SettingSegmented(tr("Contador de desempenho", "Performance overlay"), listOf(0 to tr("Off", "Off"), 1 to "FPS", 2 to tr("Tempos", "Times"), 3 to tr("Completo", "Full")), c.overlayLevel) { v -> vm.updateDs3 { it.copy(overlayLevel = v) } }
        }
    }
}
