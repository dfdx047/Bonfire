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
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.ds3.Ds3Config
import com.dfdx047.bonfire.ds3.Ds3Device
import com.dfdx047.bonfire.ds3.Ds3Heat
import com.dfdx047.bonfire.ds3.Ds3PkgExtractor
import com.dfdx047.bonfire.ds3.Ds3Profile
import com.dfdx047.bonfire.ds3.Ds3Runtime
import com.dfdx047.bonfire.ds3.Ds3Trophies
import java.util.concurrent.atomic.AtomicBoolean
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
import kotlinx.coroutines.launch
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

@Composable
fun Ds3GamesScreen(vm: LauncherViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = vm.ds3Config
    val dev = remember { Ds3Device.get() }
    var pathText by remember(c.gameDir) { mutableStateOf(c.gameDir) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var note by remember { mutableStateOf<Pair<String, Level>?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var check by remember { mutableStateOf<Ds3Runtime.GameCheck?>(null) }
    var aot by remember { mutableStateOf<Ds3Runtime.AotState?>(null) }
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

    LaunchedEffect(c.gameDir, refresh) {
        withContext(Dispatchers.IO) {
            val chk = Ds3Runtime.checkGame(c.gameDir)
            val st = Ds3Runtime.aotState(ctx, computeHash = true)
            withContext(Dispatchers.Main) { check = chk; aot = st; storageOk = Environment.isExternalStorageManager() }
        }
    }

    fun setDir(p: String) {
        val clean = p.trimEnd('/')
        val resolved = File(clean).let { dir ->
            if (File(dir, "eboot.bin").isFile) dir.path
            else Ds3Runtime.TITLES.map { File(dir, it) }.firstOrNull { File(it, "eboot.bin").isFile }?.path
                ?: dir.listFiles()?.firstOrNull { it.isDirectory && File(it, "eboot.bin").isFile }?.path
                ?: clean
        }
        vm.updateDs3 { it.copy(gameDir = resolved) }
        vm.refreshInstalls()
    }

    var pkgStatus by remember { mutableStateOf<String?>(null) }
    var pkgProgress by remember { mutableStateOf<Float?>(null) }
    val pkgCancel = remember { AtomicBoolean(false) }
    val isPt = tr("pt", "en") == "pt"
    fun loc(pt: String, en: String): String = if (isPt) pt else en

    fun extractPkgFile(pkgFile: File) {
        if (busy != null) return
        if (!storageOk) {
            note = loc(
                "Conceda primeiro 'Acesso a todos os arquivos' antes de extrair o .PKG.",
                "Grant 'All files access' first before extracting the .PKG.",
            ) to Level.WARN
            return
        }
        pkgCancel.set(false)
        busy = "pkg"; pkgProgress = null; note = null
        pkgStatus = loc("Preparando extração de ", "Preparing extraction of ") + pkgFile.name
        scope.launch(Dispatchers.IO) {
            val info = runCatching { Ds3PkgExtractor.inspectPkg(pkgFile) }.getOrNull()
            val fit = if (info == null || !Ds3Runtime.isUsingBundledAot(ctx)) Ds3PkgExtractor.VersionFit.OK
            else Ds3PkgExtractor.versionFit(info.category, info.appVer)
            if (fit != Ds3PkgExtractor.VersionFit.OK) {
                withContext(Dispatchers.Main) {
                    busy = null; pkgProgress = null; pkgStatus = null
                    note = if (fit == Ds3PkgExtractor.VersionFit.UPDATE) loc(
                        "Este .PKG é uma atualização (${info?.appVer ?: "?"}). Ela troca o eboot.bin, e o Bonfire só roda a versão 1.00. Nada foi extraído; use só o jogo base e as DLCs.",
                        "This .PKG is an update (${info?.appVer ?: "?"}). It replaces eboot.bin, and Bonfire only runs version 1.00. Nothing was extracted; use only the base game and the DLCs.",
                    ) to Level.ERROR else loc(
                        "Este .PKG é da versão ${info?.appVer}. O Bonfire só roda a versão 1.00 do Dark Souls III. Nada foi extraído.",
                        "This .PKG is version ${info?.appVer}. Bonfire only runs version 1.00 of Dark Souls III. Nothing was extracted.",
                    ) to Level.ERROR
                }
                return@launch
            }
            val res = Ds3PkgExtractor.extractPkg(
                ctx = ctx,
                pkgFile = pkgFile,
                existingGameDir = c.gameDir,
                onProgress = { u ->
                    val frac = u.fraction
                    val detail = if (u.bytesTotal > 0L) {
                        val pct = ((frac ?: 0f) * 100f).toInt()
                        "${u.phase} ${Ds3PkgExtractor.formatSize(u.bytesDone)} / ${Ds3PkgExtractor.formatSize(u.bytesTotal)} ($pct%)"
                    } else {
                        u.phase
                    }
                    scope.launch(Dispatchers.Main) {
                        pkgStatus = detail
                        pkgProgress = frac
                    }
                },
                isCancelled = { pkgCancel.get() },
            )
            if (res.ok && res.gameDir != null) {
                scope.launch(Dispatchers.Main) {
                    pkgStatus = loc("Montando imagem do jogo (bb-prepare)...", "Preparing game image (bb-prepare)...")
                    pkgProgress = null
                }
                Ds3Runtime.ensureFiles(ctx)
                Ds3Runtime.prepare(ctx, res.gameDir)
                File(Ds3Runtime.dataDir(ctx), "boot-linked.fnv").delete()
                runCatching { Ds3Trophies.ensureIconsExtracted(res.gameDir.path) }
                val st = Ds3Runtime.aotState(ctx, computeHash = true)
                withContext(Dispatchers.Main) {
                    busy = null; pkgProgress = null; pkgStatus = null
                    setDir(res.gameDir.path)
                    aot = st
                    val verTxt = res.info?.appVer?.let { " v$it" } ?: ""
                    note = (loc("PKG extraído com sucesso: ", "PKG extracted successfully: ") +
                        "${res.info?.titleId ?: "DS3"}$verTxt (${res.gameDir.path.substringAfter("/0/")})") to Level.OK
                    refresh++
                    vm.refreshInstalls()
                }
            } else {
                withContext(Dispatchers.Main) {
                    busy = null; pkgProgress = null; pkgStatus = null
                    note = (res.error ?: loc("Falha ao extrair .PKG", "Failed to extract .PKG")) to Level.ERROR
                    refresh++
                }
            }
        }
    }

    val pickPkg = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val path = Ds3PkgExtractor.docUriToPath(uri)
        if (path != null && File(path).isFile) {
            extractPkgFile(File(path))
        } else {
            note = loc(
                "Não foi possível localizar o caminho real do .PKG. Coloque o arquivo em Download/ ou DS3/ e use o botão abaixo.",
                "Could not resolve real path for the .PKG. Place the file in Download/ or DS3/ and use the button below.",
            ) to Level.WARN
        }
    }

    val pickGame = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(::treeUriToPath)?.let { setDir(it) }
    }

    fun importFrom(dir: File) {
        if (busy != null) return
        busy = "aot"; progress = 0f; note = null
        scope.launch(Dispatchers.IO) {
            val r = runCatching { Ds3Runtime.importAot(ctx, dir) { p -> progress = p } }
            // a copia confere com o json, mas o json pode ser de outro eboot.bin: diz isso ja no resultado da importacao
            val st = if (r.isSuccess) Ds3Runtime.aotState(ctx, computeHash = true) else null
            withContext(Dispatchers.Main) {
                busy = null; progress = null
                note = r.fold({
                    if (st?.match == Ds3Runtime.AotMatch.MISMATCH) "libbbaot.so importado, mas nao serve para este jogo: ${st.note}" to Level.ERROR
                    else "libbbaot.so importado (imagem ${it.imageHash})" to Level.OK
                }, { (it.message ?: "$it") to Level.ERROR })
                refresh++
                vm.refreshInstalls()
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

        SectionCard(tr("1. Jogo (arquivo .PKG ou pasta)", "1. Game (.PKG file or folder)"), Icons.Filled.Album, subtitle = tr(
            "Selecione o arquivo .PKG do Dark Souls III (PS4 fPKG, jogo base ou DLC) para extrair direto no Bonfire, ou escolha uma pasta já extraída (com eboot.bin, sce_sys/ e dvdroot_ps4/). Só a versão 1.00 funciona: não instale atualizações.",
            "Select the Dark Souls III .PKG file (PS4 fPKG, base game or DLC) to extract directly inside Bonfire, or choose an already extracted folder (with eboot.bin, sce_sys/ and dvdroot_ps4/). Only version 1.00 works: do not install updates.",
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
            val foundPkgs = remember(refresh, storageOk) { if (storageOk) Ds3PkgExtractor.pkgCandidates() else emptyList() }
            for (pkg in foundPkgs) {
                OutlinedButton(
                    onClick = { extractPkgFile(pkg) },
                    enabled = busy == null && Ds3PkgExtractor.isToolPresent(ctx),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        tr("Extrair ", "Extract ") + "${pkg.name} (${Ds3PkgExtractor.formatSize(pkg.length())})",
                        maxLines = 1,
                    )
                }
            }
            if (busy == "pkg") {
                pkgStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val pp = pkgProgress
                if (pp != null) LinearProgressIndicator(progress = { pp }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = { pkgCancel.set(true) }) { Text(tr("Cancelar extração", "Cancel extraction")) }
            }
            OutlinedTextField(
                value = pathText, onValueChange = { pathText = it }, singleLine = true,
                label = { Text(tr("Caminho da pasta", "Folder path")) }, modifier = Modifier.fillMaxWidth(),
            )
            ButtonRow {
                OutlinedButton(onClick = { setDir(pathText) }, enabled = busy == null) { Text(tr("Usar caminho", "Use path")) }
                val guess = remember {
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
                if (chk.ok && chk.version != null && chk.version != Ds3Runtime.AOT_GAME_VERSION && Ds3Runtime.isUsingBundledAot(ctx)) {
                    StatusLine(tr(
                        "Este dump é da versão ${chk.version}. O Bonfire só roda a 1.00: extraia de novo o jogo base, sem a atualização.",
                        "This dump is version ${chk.version}. Bonfire only runs 1.00: extract the base game again, without the update.",
                    ), Level.ERROR)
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
            "Já vem embutido no Bonfire (ARM64 universal para DS3 01.00 — não precisa importar). Use o botão abaixo apenas se quiser substituir por um libbbaot.so customizado de outro dump/patch.",
            "Already bundled inside Bonfire (universal ARM64 for DS3 01.00 — no import required). Use the button below only if you want to override it with a custom libbbaot.so for another dump/patch.",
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
            val usingBundled = remember(refresh, aot) { Ds3Runtime.isUsingBundledAot(ctx) }
            val found = remember(c.gameDir, refresh) { if (usingBundled) emptyList() else Ds3Runtime.aotCandidates(c.gameDir) }
            for (dir in found) {
                Button(onClick = { importFrom(dir) }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Importar de ", "Import from ") + dir.path.removePrefix(Environment.getExternalStorageDirectory().path + "/"), maxLines = 1)
                }
            }
            ButtonRow {
                OutlinedButton(onClick = { pickAot.launch(null) }, enabled = busy == null) {
                    Text(if (usingBundled) tr("Substituir AOT (opcional)", "Override AOT (optional)") else tr("Importar de uma pasta", "Import from a folder"))
                }
                OutlinedButton(enabled = busy == null && check?.ok == true, onClick = {
                    busy = "prep"; note = null
                    scope.launch(Dispatchers.IO) {
                        val (ok, out) = Ds3Runtime.prepare(ctx, File(c.gameDir))
                        File(Ds3Runtime.dataDir(ctx), "boot-linked.fnv").delete()
                        val st = Ds3Runtime.aotState(ctx, computeHash = true)
                        withContext(Dispatchers.Main) {
                            busy = null; aot = st
                            note = if (ok) st.note to (if (st.match == Ds3Runtime.AotMatch.MATCH) Level.OK else Level.WARN) else out to Level.ERROR
                            vm.refreshInstalls()
                        }
                    }
                }) { Text(tr("Preparar e validar", "Prepare and verify")) }
            }
            if (busy != null) {
                Text(if (busy == "aot") tr("Copiando e conferindo SHA-256...", "Copying and checking SHA-256...") else tr("Montando a imagem do jogo (bb-prepare)...", "Building the game image (bb-prepare)..."), style = MaterialTheme.typography.bodySmall)
                val p = progress
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            note?.let { StatusLine(it.first, it.second) }
        }

        SectionCard(tr("Saves", "Saves"), Icons.Filled.Album, subtitle = tr(
            "Os saves do DS3 ficam em ${Ds3Runtime.savesDir().path} e entram no backup/exportação de saves do Bonfire (Mais > Saves). Para trazer saves do DS3 Recomp, exporte-os lá e copie a pasta savedata/ para cá.",
            "DS3 saves live in ${Ds3Runtime.savesDir().path} and are part of Bonfire's save backup/export (More > Saves). To bring saves from DS3 Recomp, export them there and copy the savedata/ folder here.",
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
