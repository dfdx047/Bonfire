// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.content.Context
import android.system.Os
import com.dfdx047.bonfire.BuildConfig
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.InstalledDriver
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * O runtime do Dark Souls III dentro do Bonfire (processo :ds3). Layout, tudo no armazenamento interno (o externo e
 * noexec e o runtime faz dlopen do libbbaot.so):
 *
 *   files/ds3/                 FXD_FILES do run-bionic.sh
 *     bbport/                  base: run-bionic.sh (assets), bbport.ini, bionic-local.sh, ctrl-settings.sh,
 *                              ctrl-live.state, aot/ (libbbaot.so + .json), data/ (imagem do jogo do bb-prepare),
 *                              user/ (cache de shaders, /data do jogo), logs/, audio.fifo, android-pad.state, hud.shm
 *     drivers/<id>/            Turnip do APK (driver.lib + libvulkan_freedreno.so), como o DriverManager do DS3 Recomp
 *     home/bbport, tmp/        HOME e TMPDIR do processo do jogo
 *     bbpresent.sock           socket dos quadros (libbbpresent)
 *
 * Os programas (bb-probe, bb-prepare) e bibliotecas do runtime ficam no nativeLibraryDir (tools/ds3/package_runtime.sh).
 * Os saves ficam no externo, em AppPaths.userDataDir(DS3)/savedata (BB_SAVEDATA_DIR), como os dos outros jogos
 * (SaveManager faz o backup dessa pasta).
 */
object Ds3Runtime {
    const val TAG = "BonfireDs3"
    const val AOT_SO = "libbbaot.so"
    const val AOT_JSON = "libbbaot.json"
    /** As versoes do eboot.bin com codigo nativo no APK: arquivo em lib/arm64-v8a e o json dele em assets/ds3. */
    private val BUNDLED_AOT = mapOf("01.00" to (AOT_SO to AOT_JSON), "01.03" to ("libbbaot103.so" to "libbbaot103.json"))
    val AOT_VERSIONS: Set<String> get() = BUNDLED_AOT.keys
    /** Em ds3/bbport: registro da camada Mali com os pipelines que derrubaram o driver (D2). */
    const val MALI_GUARD_DIR = "mali_pipelines"
    /** O libbbaot.json que este runtime aceita (NativeCpu.java do DS3 Recomp v0.2). */
    private const val AOT_FORMAT = 1
    private const val AOT_ABI = 2
    private const val AOT_KIND = "bb-recomp-aot"
    val TITLES = listOf("CUSA03388", "CUSA03365", "CUSA07439")

    /** Turnip do APK (assets/ds3/drivers): id da pasta, zip, para que GPUs. */
    data class BundledDriver(val id: String, val zip: String, val label: String)
    val GEN8 = BundledDriver("turnip-gen8-v39-patched", "Turnip_Gen8_V39_Patched.zip", "Turnip Gen8 V39-patched")
    val R3 = BundledDriver("turnip-v27-r3", "Turnip_v27.0.0-R3.zip", "Turnip v27.0.0-R3")
    val BUNDLED = listOf(GEN8, R3)

    fun files(ctx: Context) = File(ctx.filesDir, "ds3")
    fun base(ctx: Context) = File(files(ctx), "bbport")
    fun aotDir(ctx: Context) = File(base(ctx), "aot")
    fun dataDir(ctx: Context) = File(base(ctx), "data")
    fun logFile(ctx: Context): File {
        AppPaths.init(ctx)
        return AppPaths.lastRunLog(SoulsGame.DS3)
    }
    fun savesDir(): File = File(AppPaths.userDataDir(SoulsGame.DS3), "savedata")
    fun libDir(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir)
    fun maliLayer(ctx: Context): File? = File(libDir(ctx), "libVkLayer_bonfire_mali.so").takeIf { it.isFile }

    /** O APK leva o runtime + AOT (build com -Pds.buildDs3) e todos os binarios foram extraidos. */
    fun runtimePresent(ctx: Context): Boolean {
        if (!BuildConfig.HAS_DS3) return false
        val dir = libDir(ctx)
        return listOf(
            *BUNDLED_AOT.values.map { it.first }.toTypedArray(),
            Ds3PkgExtractor.PKG_TOOL_BIN,
            "libbbprobe.so",
            "libbbprepare.so",
            "libbbgpu.so",
            "libbbcpu.so",
            "libbbpresent.so",
            "libc++_bbrt.so",
        ).all { File(dir, it).isFile }
    }

    // ------------------------------------------------------------------ jogo

    data class GameCheck(
        val dir: File,
        val ok: Boolean,
        val titleId: String?,
        val version: String?,
        val problem: String?,
        val hasDlc1: Boolean = false,
        val hasDlc2: Boolean = false,
    )

    /** A pasta do dump: eboot.bin + sce_sys/param.sfo de um DS3 conhecido (o mesmo teste do GameCheck.java). */
    /** A pasta com o eboot.bin: a propria, a CUSA dentro dela ou qualquer subpasta direta que o tenha. */
    fun findGameDir(path: String): String {
        val clean = path.trim().trimEnd('/')
        val dir = File(clean)
        if (clean.isEmpty() || File(dir, "eboot.bin").isFile) return clean
        return TITLES.map { File(dir, it) }.firstOrNull { File(it, "eboot.bin").isFile }?.path
            ?: dir.listFiles()?.filter { it.isDirectory && !it.name.endsWith("-update") && File(it, "eboot.bin").isFile }?.minByOrNull { it.name }?.path
            ?: clean
    }

    fun checkGame(path: String): GameCheck {
        val dir = File(path)
        if (path.isBlank() || !dir.isDirectory) return GameCheck(dir, false, null, null, if (path.isBlank()) "escolha a pasta do dump (a que tem eboot.bin)" else if (!dir.exists()) "pasta nao encontrada: $path" else "sem acesso a $path: conceda 'Acesso a todos os arquivos'")
        if (!File(dir, "eboot.bin").isFile) return GameCheck(dir, false, null, null, "sem eboot.bin: escolha a pasta CUSA07439 do dump (a que tem eboot.bin, sce_sys/ e dvdroot_ps4/)")
        val sfo = runCatching { Sfo.parse(File(dir, "sce_sys/param.sfo").readBytes()) }.getOrNull()
        val title = sfo?.get("TITLE_ID")?.toString()
        val ver = sfo?.get("APP_VER")?.toString() ?: sfo?.get("VERSION")?.toString()
        if (title != null && title !in TITLES) return GameCheck(dir, false, title, ver, "$title nao e Dark Souls III (aceitos: ${TITLES.joinToString()})")
        val dvdroot = File(dir, "dvdroot_ps4")
        val hasDlc1 = File(dvdroot, "map/m45_00_00_00").isDirectory || File(dvdroot, "chr/c0000_dlc1.anibnd.dcx").isFile || File(dir, "DLC1.bdt").isFile
        val hasDlc2 = File(dvdroot, "map/m50_00_00_00").isDirectory || File(dvdroot, "chr/c0000_dlc2.anibnd.dcx").isFile || File(dir, "DLC2.bdt").isFile
        if (!dvdroot.isDirectory && !File(dir, "Data0.bdt").isFile && !File(dir, "data1.bdt").isFile) {
            return GameCheck(dir, true, title, ver, "sem dvdroot_ps4/ (dump incompleto?)", hasDlc1, hasDlc2)
        }
        if (!File(dir, "sce_module/libc.prx").isFile && !File(dir, "sce_module").isDirectory) {
            return GameCheck(dir, true, title, ver, "sem sce_module/ (dump incompleto?)", hasDlc1, hasDlc2)
        }
        return GameCheck(dir, true, title, ver, null, hasDlc1, hasDlc2)
    }

    // ------------------------------------------------------------------ codigo nativo (libbbaot.so)

    data class AotInfo(
        val imageHash: String, val soSha256: String, val soSize: Long, val gameId: String?, val gameVersion: String?,
        val catalogHash: String?, val tool: String?, val created: String?,
    )

    class AotProblem(msg: String) : Exception(msg)

    fun parseAot(text: String): AotInfo {
        val m = runCatching { JSONObject(text) }.getOrElse { throw AotProblem("libbbaot.json ilegivel: ${it.message}") }
        if (m.optString("kind") != AOT_KIND) throw AotProblem("o arquivo nao e um libbbaot.json do bb-recomp")
        if (m.optInt("format", -1) != AOT_FORMAT) throw AotProblem("formato ${m.optInt("format", -1)} (o runtime le $AOT_FORMAT)")
        val abi = m.optInt("abi_version", -1)
        if (abi != AOT_ABI) throw AotProblem("ABI $abi (o runtime exige $AOT_ABI): gere de novo com a ferramenta 1.2.0")
        val info = AotInfo(
            imageHash = m.optString("image_hash"), soSha256 = m.optString("so_sha256"), soSize = m.optLong("so_size", 0),
            gameId = m.optString("game_id").ifEmpty { null }, gameVersion = m.optString("game_version").ifEmpty { null },
            catalogHash = m.optString("catalog_hash").ifEmpty { null }, tool = m.optString("tool").ifEmpty { null },
            created = m.optString("created").ifEmpty { null },
        )
        if (info.imageHash.length != 16 || info.soSha256.length != 64 || info.soSize <= 0) throw AotProblem("libbbaot.json incompleto")
        return info
    }

    @Volatile private var bundled: Map<String, AotInfo>? = null

    /** Le uma vez os metadados das bibliotecas embutidas no APK (chamado em AppPaths.init). */
    fun primeBundledAot(ctx: Context): Map<String, AotInfo> = bundled ?: BUNDLED_AOT.mapNotNull { (version, names) ->
        val so = File(libDir(ctx), names.first)
        val info = if (!so.isFile || so.length() <= 0L) null else runCatching {
            parseAot(ctx.assets.open("ds3/${names.second}").bufferedReader().use { it.readText() }).takeIf { so.length() == it.soSize }
        }.getOrNull()
        info?.let { version to it }
    }.toMap().also { bundled = it }

    /** O codigo nativo embutido para a versao [version] do jogo. */
    fun bundledAot(ctx: Context, version: String?): AotInfo? = primeBundledAot(ctx)[version ?: "01.00"]

    /** A biblioteca importada a mao vale para a versao de que foi feita; nas outras vale a embutida. */
    private fun pickAot(custom: AotInfo?, builtin: AotInfo?, version: String?): AotInfo? = when {
        custom == null -> builtin
        builtin == null || version == null || custom.gameVersion == null || custom.gameVersion == version -> custom
        else -> builtin
    }

    /** O codigo nativo que a versao [version] do jogo vai usar. */
    fun activeAot(ctx: Context, version: String?): AotInfo? =
        pickAot(installedAotIn(aotDir(ctx)), bundledAot(ctx, version), version)

    fun isUsingBundledAot(ctx: Context, version: String?): Boolean =
        activeAot(ctx, version).let { it != null && it === bundledAot(ctx, version) }

    /** O estado do DS3 para a tela inicial e a de jogos (GameFiles.inspect): pasta do dump + codigo nativo. */
    fun inspectInstall(): com.dfdx047.bonfire.data.GameInstallInfo {
        val cfg = Ds3Config.load()
        val chk = checkGame(cfg.gameDir)
        val baseDir = File(AppPaths.internalDir, "ds3/bbport")
        val version = Ds3Overlay.gameVersion(cfg)
        val aot = pickAot(installedAotIn(File(baseDir, "aot")), bundled?.get(version ?: "01.00"), version)
        val cachedFnv = runCatching {
            val boot = File(baseDir, "data/boot-linked.bin")
            val cache = File(baseDir, "data/boot-linked.fnv")
            if (boot.isFile && cache.isFile) {
                val parts = cache.readText().trim().split(" ")
                if (parts.size == 2 && parts[0] == "${boot.length()}:${boot.lastModified()}" && parts[1].length == 16) parts[1] else null
            } else null
        }.getOrNull()
        val aotMismatch = aot != null && cachedFnv != null && !cachedFnv.equals(aot.imageHash, ignoreCase = true)
        val status = when {
            !chk.ok && chk.titleId != null -> com.dfdx047.bonfire.data.InstallStatus.WRONG_GAME
            !chk.ok -> com.dfdx047.bonfire.data.InstallStatus.MISSING
            chk.problem != null || aot == null -> com.dfdx047.bonfire.data.InstallStatus.PARTIAL
            else -> com.dfdx047.bonfire.data.InstallStatus.READY
        }
        return com.dfdx047.bonfire.data.GameInstallInfo(
            SoulsGame.DS3, status, fromIso = false, xexFound = chk.ok, xexTitleId = chk.titleId,
            xexSha1Short = aot?.imageHash, versionMismatch = aotMismatch,
        )
    }

    fun installedAotIn(dir: File): AotInfo? {
        val so = File(dir, AOT_SO)
        val json = File(dir, AOT_JSON)
        if (!so.isFile || !json.isFile) return null
        val info = runCatching { parseAot(json.readText()) }.getOrNull() ?: return null
        return info.takeIf { so.length() == it.soSize }
    }

    /** Onde procurar um libbbaot.so para importar: a pasta escolhida, ou aot/ dentro dela (o lugar do DS3 Recomp). */
    fun findAotSource(dir: File): File? = listOf(dir, File(dir, "aot")).firstOrNull {
        File(it, AOT_SO).isFile && File(it, AOT_JSON).isFile
    }

    /** Pastas com um libbbaot.so + json a oferecer: aot/ do jogo, Download/ e as subpastas de Download/ e de DS3/. */
    fun aotCandidates(gameDir: String): List<File> {
        val sd = android.os.Environment.getExternalStorageDirectory()
        val roots = ArrayList<File>()
        if (gameDir.isNotBlank()) roots += File(gameDir, "aot")
        for (top in listOf(File(sd, "Download"), File(sd, "DS3"))) {
            roots += top
            top.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.let { roots += it; it.forEach { d -> roots += File(d, "aot") } }
        }
        return roots.filter { File(it, AOT_SO).isFile && File(it, AOT_JSON).isFile }.distinctBy { it.canonicalPath }.take(4)
    }

    /** Copia libbbaot.so + json para o armazenamento interno, conferindo tamanho e SHA-256 do json. */
    fun importAot(ctx: Context, from: File, progress: (Float) -> Unit = {}): AotInfo {
        val src = findAotSource(from) ?: throw AotProblem("nenhum par libbbaot.so + libbbaot.json em ${from.path} (nem em aot/): copie os dois arquivos gerados pela ferramenta AOT para essa pasta")
        val info = parseAot(File(src, AOT_JSON).readText())
        val so = File(src, AOT_SO)
        if (so.length() != info.soSize) throw AotProblem("libbbaot.so tem ${so.length()} bytes; o json descreve ${info.soSize}")
        val dir = aotDir(ctx).apply { mkdirs() }
        val part = File(dir, "$AOT_SO.part")
        val sha = MessageDigest.getInstance("SHA-256")
        so.inputStream().use { input ->
            FileOutputStream(part).use { out ->
                val buf = ByteArray(1 shl 20)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    sha.update(buf, 0, n)
                    out.write(buf, 0, n)
                    done += n
                    progress(done.toFloat() / info.soSize)
                }
                out.fd.sync()
            }
        }
        val got = sha.digest().joinToString("") { "%02x".format(it) }
        if (!got.equals(info.soSha256, true)) {
            part.delete()
            throw AotProblem("libbbaot.so danificado ou de outro build (SHA-256 $got, o json espera ${info.soSha256}): copie de novo os dois arquivos")
        }
        File(dir, "libbbaot.verified").delete()
        if (!part.renameTo(File(dir, AOT_SO))) throw AotProblem("nao foi possivel gravar ${dir.path}")
        File(src, AOT_JSON).copyTo(File(dir, AOT_JSON), overwrite = true)
        val f = File(dir, AOT_SO)
        File(dir, "libbbaot.verified").writeText("${f.length()}:${f.lastModified()}:${info.soSha256.lowercase(Locale.ROOT)}\n")
        return info
    }

    /** FNV-1a da imagem dentro do boot-linked.bin (BBPROBE5): o image hash do bb-recomp (NativeCpu.imageHash). */
    fun imageHash(boot: File): String {
        RandomAccessFile(boot, "r").use { f ->
            val head = ByteArray(8 + 12 * 8)
            f.readFully(head)
            if (String(head, 0, 8, Charsets.US_ASCII) != "BBPROBE5") throw AotProblem("imagem do jogo nao e BBPROBE5")
            val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            val size = b.getLong(8); val ns = b.getLong(24); val nr = b.getLong(32); val ni = b.getLong(40)
            val mc = b.getLong(8 + 11 * 8)
            if (size <= 0 || size > (512L shl 20) || mc < 1 || mc > 16 || ns > 64) throw AotProblem("cabecalho da imagem invalido")
            f.seek(head.size + mc * 7 * 8)
            val nb = ByteArray(8); f.readFully(nb)
            val bindings = ByteBuffer.wrap(nb).order(ByteOrder.LITTLE_ENDIAN).long
            val start = f.filePointer + bindings * 24 + ns * 24 + ni * 128 + nr * 32
            if (start + size != f.length()) throw AotProblem("tamanho da imagem nao bate com o cabecalho")
            f.seek(start)
            var h = 1469598103934665603L
            var left = size
            val buf = ByteArray(1 shl 20)
            while (left > 0) {
                val n = f.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (n <= 0) throw AotProblem("imagem curta")
                for (i in 0 until n) { h = h xor (buf[i].toLong() and 0xff); h *= 0x100000001b3L }
                left -= n
            }
            return String.format(Locale.ROOT, "%016x", h)
        }
    }

    /** O hash da imagem preparada (cache em data/boot-linked.fnv, como o DS3 Recomp), ou null sem imagem. */
    fun deviceImageHash(ctx: Context): String? {
        val boot = File(dataDir(ctx), "boot-linked.bin")
        if (!boot.isFile) return null
        val key = "${boot.length()}:${boot.lastModified()}"
        val cache = File(dataDir(ctx), "boot-linked.fnv")
        runCatching { cache.readText().trim().split(" ") }.getOrNull()?.let {
            if (it.size == 2 && it[0] == key && it[1].length == 16) return it[1]
        }
        val hash = runCatching { imageHash(boot) }.getOrNull() ?: return null
        runCatching { cache.writeText("$key $hash\n") }
        return hash
    }

    /** Roda o bb-prepare (monta data/boot-linked.bin a partir do eboot.bin; nada faz quando ja bate). */
    fun prepare(ctx: Context, gameDir: File): Pair<Boolean, String> {
        val data = dataDir(ctx).apply { mkdirs() }
        val pb = ProcessBuilder(File(libDir(ctx), "libbbprepare.so").path, gameDir.path, data.path).redirectErrorStream(true)
        pb.environment().apply { clear(); put("PATH", "/system/bin"); put("BB_SKIP_GAME_CHECK", "1"); put("TMPDIR", tmpDir(ctx).path) }
        tmpDir(ctx).mkdirs()
        return runCatching {
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            val ok = p.waitFor() == 0 && File(data, "boot-linked.bin").isFile
            ok to out.trim().lines().takeLast(6).joinToString("\n")
        }.getOrElse { false to (it.message ?: it.toString()) }
    }

    private fun tmpDir(ctx: Context) = File(files(ctx), "tmp")

    enum class AotMatch { MISSING, MATCH, MISMATCH, UNKNOWN }

    data class AotState(val info: AotInfo?, val match: AotMatch, val deviceHash: String?, val note: String)

    fun aotState(ctx: Context, computeHash: Boolean): AotState {
        val version = Ds3Overlay.gameVersion(Ds3Config.load())
        val info = activeAot(ctx, version) ?: return AotState(null, AotMatch.MISSING, null, "sem codigo nativo para a versao ${version ?: "?"} do jogo")
        val bundled = isUsingBundledAot(ctx, version)
        val prefix = if (bundled) "Embutido no Bonfire — " else ""
        val dev = if (computeHash) deviceImageHash(ctx) else null
        return when {
            dev == null -> AotState(
                info,
                if (bundled) AotMatch.MATCH else AotMatch.UNKNOWN,
                null,
                if (bundled) "Embutido no Bonfire (pronto para iniciar)" else "imagem do jogo ainda nao preparada: toque em Preparar e validar",
            )
            dev.equals(info.imageHash, true) -> AotState(info, AotMatch.MATCH, dev, "${prefix}imagem $dev confere")
            else -> AotState(info, AotMatch.MISMATCH, dev, "libbbaot.so foi gerado para outro eboot.bin (imagem ${info.imageHash}; este dump ${dev}): importe o AOT correspondente ou use o dump ${AOT_VERSIONS.joinToString(" ou ")}")
        }
    }

    // ------------------------------------------------------------------ arquivos do runtime

    /** Copia o run-bionic.sh, bbport.default.ini e libbbaot.json do APK quando o APK mudou (e cria as pastas). */
    fun ensureFiles(ctx: Context) {
        val base = base(ctx).apply { mkdirs() }
        File(files(ctx), "home/bbport").mkdirs()
        tmpDir(ctx).mkdirs()
        File(base, "logs").mkdirs()
        File(base, "user").mkdirs()
        val stamp = "${BuildConfig.VERSION_CODE}:${ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime}"
        val marker = File(base, ".bonfire-assets")
        if (marker.isFile && marker.readText() == stamp && File(base, "run-bionic.sh").isFile) return
        for (name in listOf("run-bionic.sh", "bbport.default.ini")) {
            ctx.assets.open("ds3/$name").use { input -> writeAtomically(File(base, name)) { input.copyTo(it) } }
        }
        for ((_, json) in BUNDLED_AOT.values) runCatching {
            ctx.assets.open("ds3/$json").use { input -> writeAtomically(File(base, json)) { input.copyTo(it) } }
        }
        marker.writeText(stamp)
    }

    /** Instala o Turnip do APK em files/ds3/drivers/<id>/ (driver.lib nomeia a biblioteca) e devolve o id. */
    fun ensureDriver(ctx: Context, d: BundledDriver): String? {
        val dir = File(files(ctx), "drivers/${d.id}")
        val lib = File(dir, "driver.lib")
        if (lib.isFile && File(dir, lib.readText().trim()).isFile) return d.id
        return runCatching {
            dir.deleteRecursively(); dir.mkdirs()
            var libName = "libvulkan_freedreno.so"
            ZipInputStream(ctx.assets.open("ds3/drivers/${d.zip}")).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = File(e.name).name
                    if (e.isDirectory || name.isEmpty()) continue
                    val out = if (name == "meta.json") File(dir, "driver.json") else File(dir, name)
                    FileOutputStream(out).use { zip.copyTo(it) }
                    if (name == "meta.json") {
                        runCatching { JSONObject(out.readText()).optString("libraryName") }.getOrNull()
                            ?.takeIf { it.isNotBlank() }?.let { libName = it }
                    }
                }
            }
            check(File(dir, libName).isFile) { "zip sem $libName" }
            lib.writeText(libName)
            d.id
        }.getOrElse {
            android.util.Log.e(TAG, "driver ${d.id}: $it")
            dir.deleteRecursively()
            null
        }
    }

    data class DriverPick(val id: String, val why: String, val maliLayer: String?)

    const val IMPORTED_DRIVER = "importado"

    /** Copia o driver ativo da aba Drivers para onde o run-bionic.sh procura (files/ds3/drivers/<id>/ com driver.lib). */
    private fun ensureImportedDriver(ctx: Context, d: InstalledDriver): String? {
        val dir = File(files(ctx), "drivers/$IMPORTED_DRIVER")
        val stamp = File(dir, ".origem")
        val want = "${d.name}|${d.version}|${d.library.name}|${d.library.length()}|${d.library.lastModified()}"
        if (runCatching { stamp.readText() }.getOrNull() == want && File(dir, d.library.name).isFile) return IMPORTED_DRIVER
        return runCatching {
            dir.deleteRecursively(); dir.mkdirs()
            d.library.parentFile!!.listFiles()!!.filter { it.isFile && !it.name.startsWith(".") }
                .forEach { it.copyTo(File(dir, it.name), overwrite = true) }
            File(dir, "driver.lib").writeText(d.library.name)
            stamp.writeText(want)
            IMPORTED_DRIVER
        }.getOrElse {
            android.util.Log.e(TAG, "driver importado ${d.name}: $it")
            dir.deleteRecursively()
            null
        }
    }

    /** O driver Vulkan do DS3: o importado na aba Drivers, se houver um ativo; senao o Turnip do APK pela classe da GPU (Gen8 no 8xx, R3 no 6xx/7xx), o do sistema, ou a
     *  camada Mali do Bonfire (quando empacotada) por cima do driver do sistema no Mali. */
    fun pickDriver(ctx: Context, cfg: Ds3Config, dev: Ds3Device): DriverPick {
        val layer = maliLayer(ctx)?.path
        fun bundled(d: BundledDriver, why: String) =
            ensureDriver(ctx, d)?.let { DriverPick(it, why, null) } ?: DriverPick("system", "${d.label} nao instalou: driver do sistema", null)
        if (cfg.driver == "auto" || cfg.driver == IMPORTED_DRIVER) {
            // A camada Mali foi feita para o driver da Arm e chama o do sistema por baixo: com um importado (PanVK) nao entra.
            val active = DriverRepository.activeDriverInfo()
            val id = active?.takeIf { DriverRepository.validateCompatibility(it) == null }?.let { ensureImportedDriver(ctx, it) }
            if (active != null && id != null) return DriverPick(id, "${active.name} (aba Drivers)", null)
            if (active != null) AppLog.w("ds3", "Driver importado ${active.name} nao serve para o DS3: escolha automatica")
        }
        return when (cfg.driver) {
            "system" -> DriverPick("system", "driver do sistema (escolha do usuario)", null)
            GEN8.id -> bundled(GEN8, "${GEN8.label} (escolha do usuario)")
            R3.id -> bundled(R3, "${R3.label} (escolha do usuario)")
            "mali_layer" -> DriverPick("system", "camada Mali do Bonfire (escolha do usuario)", layer)
            else -> when (dev.gpuClass) {
                Ds3Device.GpuClass.ADRENO8 -> bundled(GEN8, "automatico: ${GEN8.label} para ${dev.name}")
                Ds3Device.GpuClass.ADRENO7, Ds3Device.GpuClass.ADRENO6 -> bundled(R3, "automatico: ${R3.label} para ${dev.name}")
                Ds3Device.GpuClass.MALI -> if (layer != null) DriverPick("system", "automatico: camada Mali do Bonfire", layer)
                    else DriverPick("system", "automatico: driver do sistema (${dev.name})", null)
                Ds3Device.GpuClass.OTHER -> DriverPick("system", "automatico: driver do sistema (${dev.name})", null)
            }
        }
    }

    /** Escreve bbport.ini (padrao do APK + escolhas do Bonfire por cima), ctrl-settings.sh, ctrl-live.state e
     *  bionic-local.sh antes de cada inicio. */
    fun writeLaunchFiles(ctx: Context, cfg: Ds3Config, dev: Ds3Device, displayW: Int, displayH: Int, pick: DriverPick) {
        val base = base(ctx)
        val sb = StringBuilder()
        sb.append(File(base, "bbport.default.ini").readText())
        sb.append("\n# ---- Bonfire (Ds3Config.kt, reescrito a cada inicio a partir do ds3.toml; a ultima linha de cada chave vale) ----\n")
        for ((k, v) in cfg.bbportIni(displayW, displayH)) sb.append(k).append('=').append(v).append('\n')
        writeText(File(base, "bbport.ini"), sb.toString())
        val live = File(base, "ctrl-live.state")
        writeText(File(base, "ctrl-settings.sh"), cfg.ctrlSettingsSh(live, dev))
        writeText(live, cfg.ctrlLive(dev))
        // O arquivo da memoria do jogo cresce ate o que o jogo toca (uns 5 GB). Sem espaco, escrever nele mata o processo.
        val guestMemory = File(base, "gmem").takeIf { dev.lowRam && base.usableSpace > 7L shl 30 && (it.isDirectory || it.mkdirs()) }
        if (dev.lowRam && guestMemory == null) {
            AppLog.w("ds3", "Pouca RAM e so ${base.usableSpace shr 20} MB livres: memoria do jogo fica na zram")
        }
        val maliGuard = File(base, MALI_GUARD_DIR).takeIf { pick.maliLayer != null && (it.isDirectory || it.mkdirs()) }
        var local = cfg.bionicLocal(dev, pick.maliLayer, guestMemory?.absolutePath, maliGuard?.absolutePath)
        if (cfg.turnipSysmem == "on" && !dev.turnipSysmemByDefault) local += "export TU_DEBUG=sysmem\n"
        val envOverride = File(AppPaths.appDir, "ds3_env.txt")
        if (envOverride.isFile) {
            runCatching {
                envOverride.readLines().forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEach
                    val clean = if (line.startsWith("export ")) line.removePrefix("export ").trim() else line
                    val eq = clean.indexOf('=')
                    if (eq > 0) {
                        val k = clean.substring(0, eq).trim()
                        val v = clean.substring(eq + 1).trim().removeSurrounding("\"")
                        if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                            local += "export $k='" + v.replace("'", "'\\''") + "'\n"
                        }
                    }
                }
            }
        }
        writeText(File(base, "bionic-local.sh"), local)
    }

    /** ctrl-live.state inteiro de novo (o jogo o rele cerca de uma vez por segundo). */
    fun writeLive(ctx: Context, cfg: Ds3Config, hudHide: Boolean = false, fpsCap: Int = 0) {
        var text = cfg.ctrlLive() + "BONFIRE_FPS_CAP=$fpsCap\n"
        if (hudHide) text = text.replace("DS3_HUD_HIDE=0", "DS3_HUD_HIDE=1")
        writeText(File(base(ctx), "ctrl-live.state"), text)
    }

    /** O processo do jogo: /system/bin/sh run-bionic.sh game, ambiente limpo como o MainActivity do DS3 Recomp. */
    fun processBuilder(
        ctx: Context, gameDir: File, screenW: Int, screenH: Int, pick: DriverPick, hudFile: File?, extra: Map<String, String> = emptyMap(),
    ): ProcessBuilder {
        val files = files(ctx)
        val base = base(ctx)
        val lib = libDir(ctx)
        val b = ProcessBuilder("/system/bin/sh", File(base, "run-bionic.sh").path, "game")
        val env = b.environment()
        env.clear()
        env["PATH"] = "/system/bin"
        env["HOME"] = File(files, "home/bbport").path
        env["LANG"] = "C.UTF-8"
        env["TMPDIR"] = tmpDir(ctx).path
        env["FXD_FILES"] = files.path
        env["BB_ANDROID_INPUT"] = "1"
        env["BB_PROBE_BIN"] = File(lib, "libbbprobe.so").path
        env["BB_PREPARE_BIN"] = File(lib, "libbbprepare.so").path
        env["BB_LIB_DIR"] = lib.path
        // Sem uma biblioteca importada para esta versao do jogo, usa a embutida direto do APK.
        val version = checkGame(gameDir.path).version
        if (isUsingBundledAot(ctx, version)) {
            env["BB_AOT"] = File(lib, BUNDLED_AOT.getValue(version ?: "01.00").first).path
        }
        env["BB_GAME_DIR"] = gameDir.path
        env["BB_APP0_DIR"] = gameDir.path
        val saves = savesDir()
        if (saves.isDirectory || saves.mkdirs()) env["BB_SAVEDATA_DIR"] = saves.path
        val (frameW, frameH) = frameSize(screenW, screenH, mali = pick.maliLayer != null)
        env["BB_SCREEN_W"] = frameW.toString()
        env["BB_SCREEN_H"] = frameH.toString()
        env["BB_GPU_DRIVER"] = pick.id
        env["BB_GPU_DRIVER_WHY"] = pick.why
        if (hudFile != null) env["DS3_HUD_FILE"] = hudFile.path
        // A pasta ja foi conferida (checkGame: param.sfo com um title id do DS3): o run-bionic.sh pula o bb-probe --game-id.
        if (checkGame(gameDir.path).ok) env["BB_GAME_KIND"] = "ds3"
        env.putAll(extra)
        return b
    }

    /**
     * Tamanho do quadro entregue a tela. O jogo termina a imagem em 1920x1080; numa tela maior a GPU ainda a ampliava e
     * montava com as barras pretas, duas copias de tela inteira. O SurfaceControl amplia sem a GPU (bbpresent.c ajusta o
     * quadro a janela). Poco X6 Pro: 20,2 -> 18,8 milhoes de ciclos da GPU
     * por quadro, mesma imagem. So na Mali, onde foi medido.
     */
    internal fun frameSize(screenW: Int, screenH: Int, mali: Boolean): Pair<Int, Int> =
        if (mali && screenW >= 1920 && screenH >= 1080) 1920 to 1080 else screenW to screenH

    /** O FIFO do som precisa existir antes do script (ele so exporta BB_AUDIO_FIFO para um FIFO que ja existe). */
    fun ensureFifo(f: File) {
        runCatching {
            val isFifo = f.exists() && android.system.OsConstants.S_ISFIFO(Os.stat(f.path).st_mode)
            if (f.exists() && !isFifo) f.delete()
            if (!f.exists()) Os.mkfifo(f.path, 0x180)
        }.onFailure { android.util.Log.e(TAG, "audio fifo: $it") }
    }

    fun writeText(f: File, text: String) = writeAtomically(f) { it.write(text.toByteArray()) }

    private fun writeAtomically(f: File, body: (FileOutputStream) -> Unit) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use(body)
        if (!tmp.renameTo(f)) { f.delete(); check(tmp.renameTo(f)) { "rename ${f.path}" } }
    }
}

/** param.sfo do PS4 (Sfo.java do DS3 Recomp): chaves texto e inteiras. */
internal object Sfo {
    fun parse(d: ByteArray): Map<String, Any> {
        fun u32(at: Int): Long = (d[at].toLong() and 0xff) or ((d[at + 1].toLong() and 0xff) shl 8) or
            ((d[at + 2].toLong() and 0xff) shl 16) or ((d[at + 3].toLong() and 0xff) shl 24)
        fun u16(at: Int): Int = (d[at].toInt() and 0xff) or ((d[at + 1].toInt() and 0xff) shl 8)
        require(d.size >= 20 && d[1] == 'P'.code.toByte() && d[2] == 'S'.code.toByte() && d[3] == 'F'.code.toByte())
        val keyStart = u32(8).toInt(); val dataStart = u32(12).toInt(); val count = u32(16).toInt()
        val out = LinkedHashMap<String, Any>()
        for (i in 0 until count) {
            val e = 20 + 16 * i
            if (e + 16 > d.size) break
            val keyAt = keyStart + u16(e)
            val fmt = u16(e + 2); val len = u32(e + 4).toInt(); val dataAt = dataStart + u32(e + 12).toInt()
            var end = keyAt
            while (end < d.size && d[end] != 0.toByte()) end++
            val key = String(d, keyAt, end - keyAt, Charsets.US_ASCII)
            if (dataAt >= d.size) continue
            if (fmt == 0x0404) out[key] = u32(dataAt)
            else {
                var stop = dataAt
                val lim = minOf(dataAt + len, d.size)
                while (stop < lim && d[stop] != 0.toByte()) stop++
                out[key] = String(d, dataAt, stop - dataAt, Charsets.UTF_8)
            }
        }
        return out
    }
}
