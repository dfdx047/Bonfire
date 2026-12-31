// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.drivers

import android.content.Context
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.Http
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream

data class DriverSource(
    val owner: String,
    val repo: String,
    val label: String,
    val short: String = owner,
    val assetFilter: Regex? = null,
) {
    val apiUrl get() = "https://api.github.com/repos/$owner/$repo/releases?per_page=20"
    val pageUrl get() = "https://github.com/$owner/$repo/releases"
}

data class DriverAsset(val name: String, val url: String, val size: Long)
data class DriverRelease(val source: DriverSource, val tag: String, val title: String, val date: String, val assets: List<DriverAsset>)

data class InstalledDriver(
    val dir: File,
    val name: String,
    val description: String,
    val version: String,
    val author: String,
    val library: File,
    val kind: DriverKind,
    val minApi: Int = 0,
)

enum class DriverKind { TURNIP, QUALCOMM, RADV, PANVK, OTHER }

object DriverRepository {
    val TURNIP_SOURCES = listOf(
        DriverSource("MrPurple666", "purple-turnip", "Mr. Purple — Purple Turnip", "MrPurple"),
        DriverSource("StevenMXZ", "freedreno_turnip-CI", "StevenMXZ — Turnip CI", "StevenMXZ"),
        DriverSource("K11MCH1", "AdrenoToolsDrivers", "K11MCH1 — AdrenoTools", "K11MCH1"),
        DriverSource("bmdhacks", "armsx2-turnip", "ARMSX2 — Turnip (A6xx/A7xx)", "ARMSX2"),
    )

    val RADV_SOURCES = listOf(
        DriverSource("JimVulkan", "radv-xclipse", "JimVulkan — RADV Xclipse", "JimVulkan"),
        DriverSource("Matheus-TestUser1", "radv-xclipse", "Matheus — RADV Xclipse", "Matheus"),
    )

    val PANVK_SOURCES = listOf(
        DriverSource("JimVulkan", "mali-panvk", "JimVulkan — PanVK (Mali)", "JimVulkan"),
        DriverSource(
            "zenithblue-oss", "panvk-kbase-android", "zenithblue — PanVK kbase (Mali)", "zenithblue",
            assetFilter = Regex("(-adrenotools|\\.adpkg)\\.zip$", RegexOption.IGNORE_CASE),
        ),
    )

    const val RADV_MIN_API = 34
    private val XCLIPSE_SOCS = listOf("S5E9925", "S5E9945", "S5E9955", "S5E9965", "S5E8845", "S5E8855")

    @Volatile private var gpuNameCache: String? = null

    fun sourcesForDevice(): List<DriverSource> = when {
        isAdreno() -> TURNIP_SOURCES
        isXclipse() && Build.VERSION.SDK_INT >= RADV_MIN_API -> RADV_SOURCES
        isMali() -> PANVK_SOURCES
        else -> emptyList()
    }

    fun isAdreno(): Boolean {
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else ""
        return soc.equals("QTI", true) || soc.contains("qualcomm", true) ||
            Build.HARDWARE.contains("qcom", true) || Build.BOARD.contains("msm", true) ||
            Build.BOARD.contains("sm8", true)
    }

    fun isXclipse(probe: Boolean = true): Boolean {
        if (isAdreno()) return false
        if (gpuName(probe).contains("Xclipse", true)) return true
        val soc = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL ?: "" else "").uppercase(Locale.ROOT)
        return XCLIPSE_SOCS.any { soc.startsWith(it) }
    }

    fun isMali(probe: Boolean = true): Boolean = !isAdreno() && gpuName(probe).contains("Mali", true)

    fun isMaliValhall(probe: Boolean = true): Boolean {
        if (isAdreno()) return false
        val m = Regex("Mali-G(\\d+)", RegexOption.IGNORE_CASE).find(gpuName(probe)) ?: return false
        val n = m.groupValues[1].toIntOrNull() ?: return false
        return n >= 100 || n == 57 || n == 68 || n == 77 || n == 78
    }

    fun kindOf(libraryName: String, metaText: String = ""): DriverKind {
        val n = (libraryName + " " + metaText).lowercase(Locale.ROOT)
        return when {
            "radeon" in n || "radv" in n -> DriverKind.RADV
            "panfrost" in n || "panvk" in n -> DriverKind.PANVK
            "freedreno" in n || "turnip" in n || "purple" in n || "mesa" in n -> DriverKind.TURNIP
            "qualcomm" in n || "adreno" in n -> DriverKind.QUALCOMM
            else -> DriverKind.OTHER
        }
    }

    fun killGameProcess(context: Context?) {
        val ctx = context ?: return
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return
            val target = "${ctx.packageName}:game"
            val procs = am.runningAppProcesses ?: return
            for (p in procs) {
                if (p.processName == target) {
                    AppLog.i("drivers", "Encerrando processo :game (pid=${p.pid}) antes da troca")
                    android.os.Process.killProcess(p.pid)
                }
            }
        }
    }

    fun validateCompatibility(driver: InstalledDriver): String? {
        if (!driver.library.isFile || !isValidArm64Elf(driver.library)) {
            return "Arquivo de driver inválido ou arquitetura incompatível (esperado ELF ARM64)."
        }
        if (driver.minApi > 0 && Build.VERSION.SDK_INT < driver.minApi) {
            return "Este driver requer Android API ${driver.minApi} (aparelho usa API ${Build.VERSION.SDK_INT})."
        }
        val adreno = isAdreno()
        val mali = isMali(probe = true)
        val xclipse = isXclipse(probe = true)
        return when {
            mali && (driver.kind == DriverKind.TURNIP || driver.kind == DriverKind.QUALCOMM || driver.kind == DriverKind.RADV) ->
                "Driver para Adreno/Xclipse não é compatível com GPU Mali."
            xclipse && (driver.kind == DriverKind.TURNIP || driver.kind == DriverKind.QUALCOMM || driver.kind == DriverKind.PANVK) ->
                "Driver incompatível com GPU Xclipse (use RADV)."
            adreno && (driver.kind == DriverKind.RADV || driver.kind == DriverKind.PANVK) ->
                "Driver para Mali/Xclipse não é compatível com GPU Adreno."
            else -> null
        }
    }

    fun isValidArm64Elf(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 20) return@runCatching false
        val hdr = ByteArray(20)
        FileInputStream(file).use { if (it.read(hdr) < 20) return@runCatching false }
        // 0x7F 'E' 'L' 'F', class=2 (64-bit), e_machine=183 (0xB7, AArch64 LE)
        hdr[0] == 0x7F.toByte() && hdr[1] == 'E'.code.toByte() &&
            hdr[2] == 'L'.code.toByte() && hdr[3] == 'F'.code.toByte() &&
            hdr[4] == 2.toByte() &&
            (hdr[18].toInt() and 0xFF) == 0xB7 && hdr[19] == 0.toByte()
    }.getOrDefault(false)

    fun activeDriverKind(): DriverKind {
        return parseDir(AppPaths.activeDriverDir)?.kind ?: DriverKind.OTHER
    }

    fun consumeFailedMarker(): String? {
        val marker = File(AppPaths.activeDriverDir, ".failed")
        if (!marker.isFile) return null
        val reason = runCatching { marker.readText().trim() }.getOrNull().orEmpty()
        useSystem(null)
        AppLog.w("drivers", "Driver alternativo falhou e foi revertido para o sistema: $reason")
        return reason.ifBlank { "Driver Vulkan alternativo incompatível; revertido para o driver do sistema." }
    }

    fun socName(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim()
        else Build.HARDWARE

    fun gpuName(probe: Boolean = true): String {
        gpuNameCache?.let { return it }
        val file = runCatching { File(AppPaths.internalDir, "gpu_name.txt") }.getOrNull()
        val saved = runCatching { file?.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        if (!saved.isNullOrEmpty()) return saved.also { gpuNameCache = it }
        if (!probe) return ""
        return queryGlRenderer().also {
            gpuNameCache = it
            if (it.isNotEmpty()) runCatching { file?.writeText(it) }
        }
    }

    private fun queryGlRenderer(): String = try {
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        if (dpy == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(dpy, ver, 0, ver, 1)) ""
        else {
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            if (!EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, n, 0) || n[0] == 0) ""
            else {
                val ctx = EGL14.eglCreateContext(
                    dpy, configs[0], EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
                )
                val surf = EGL14.eglCreatePbufferSurface(
                    dpy, configs[0],
                    intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
                )
                val name = if (EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) GLES20.glGetString(GLES20.GL_RENDERER).orEmpty() else ""
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(dpy, surf)
                EGL14.eglDestroyContext(dpy, ctx)
                name.trim()
            }
        }
    } catch (_: Throwable) {
        ""
    }

    fun fetchReleases(source: DriverSource): List<DriverRelease> {
        val json = JSONArray(Http.getText(source.apiUrl))
        val out = ArrayList<DriverRelease>()
        for (i in 0 until json.length()) {
            val r = json.getJSONObject(i)
            val assets = r.optJSONArray("assets") ?: JSONArray()
            val list = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { a ->
                    a.optString("name").let {
                        it.endsWith(".zip", true) || it.endsWith(".adpkg", true) || it.endsWith(".so", true)
                    }
                }
                .filter { a -> source.assetFilter?.containsMatchIn(a.optString("name")) ?: true }
                .map { DriverAsset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size")) }
            if (list.isEmpty()) continue
            out += DriverRelease(
                source,
                r.optString("tag_name"),
                r.optString("name").ifBlank { r.optString("tag_name") },
                r.optString("published_at").take(10),
                list,
            )
        }
        return out
    }

    fun listInstalled(): List<InstalledDriver> {
        val root = AppPaths.driversDir
        if (!root.isDirectory) return emptyList()
        return root.listFiles()?.filter { it.isDirectory }?.mapNotNull { parseDir(it) }
            ?.sortedByDescending { it.dir.lastModified() }.orEmpty()
    }

    fun activeDriverName(): String? {
        val marker = File(AppPaths.activeDriverDir, ".active_name")
        val fromMarker = runCatching { marker.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null } }.getOrNull()
        if (fromMarker != null) return fromMarker
        // Se .active_name sumiu mas ainda ha uma .so em activeDriverDir, reflete a verdade na UI
        // para que o painel nunca mostre "Driver do sistema" enquanto o processo :game carrega PanVK/Turnip.
        return activeDriverInfo()?.name
    }

    fun libraryIn(dir: File): File? = parseDir(dir)?.library

    fun activeDriverInfo(): InstalledDriver? = parseDir(AppPaths.activeDriverDir)

    fun activate(driver: InstalledDriver, context: Context? = null) {
        validateCompatibility(driver)?.let { error(it) }
        killGameProcess(context)
        val dst = AppPaths.activeDriverDir
        val tmp = File(dst.parentFile, "driver.staging")
        tmp.deleteRecursively()
        tmp.mkdirs()
        driver.dir.copyRecursively(tmp, overwrite = true)
        File(tmp, ".active_name").writeText(driver.dir.name)
        File(tmp, ".failed").delete()
        dst.deleteRecursively()
        if (!tmp.renameTo(dst)) {
            dst.mkdirs()
            tmp.copyRecursively(dst, overwrite = true)
            tmp.deleteRecursively()
        }
        AppLog.i("drivers", "Driver ativado: ${driver.name} (${driver.library.name}, kind=${driver.kind})")
        clearShareableShaderCaches()
    }

    fun useSystem(context: Context? = null) {
        killGameProcess(context)
        AppPaths.activeDriverDir.deleteRecursively()
        // Limpa tambem a copia interna usada pelo hook_impl/libadrenotools para evitar driver residual.
        File(AppPaths.internalDir, "driver").deleteRecursively()
        val remaining = AppPaths.activeDriverDir.listFiles { _, name -> name.endsWith(".so") }.orEmpty()
        if (remaining.isNotEmpty()) {
            remaining.forEach { it.delete() }
            AppLog.w("drivers", "Limpeza extra de driver residual em ${AppPaths.activeDriverDir}")
        }
        AppLog.i("drivers", "Voltou para o driver Vulkan do sistema")
        clearShareableShaderCaches()
    }

    /**
     * Limpa caches de shaders compartilhados (.xsh / .vk.xpso) que nao sao chaveados por driver
     * (issue #8: pipelines gravados em PanVK/Turnip derrubavam libGLES_mali.so ao voltar ao sistema).
     * O cache binario vulkan_driver_pipelines_*.bin ja e chaveado por driver e permanece intacto.
     */
    fun clearShareableShaderCaches() {
        var removed = 0
        for (game in listOf(com.dfdx047.bonfire.data.SoulsGame.DS1, com.dfdx047.bonfire.data.SoulsGame.DS2)) {
            val dir = File(AppPaths.runtimeUserDataDir(game), "cache/shaders/shareable")
            if (!dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                val n = f.name.lowercase(Locale.ROOT)
                if (f.isFile && (n.endsWith(".xsh") || n.endsWith(".vk.xpso"))) {
                    if (f.delete()) removed++
                }
            }
        }
        if (removed > 0) {
            AppLog.i("drivers", "Limpeza pos-troca de driver: $removed arquivo(s) .xsh/.vk.xpso removidos")
        }
    }

    fun delete(driver: InstalledDriver, context: Context? = null) {
        if (activeDriverName() == driver.dir.name) useSystem(context)
        driver.dir.deleteRecursively()
    }

    fun download(asset: DriverAsset, onProgress: (Long, Long) -> Unit): InstalledDriver {
        val tmp = File(AppPaths.cacheDir, "drivers/${asset.name}")
        try {
            Http.download(asset.url, tmp, onProgress)
            return installFile(tmp, asset.name)
        } finally {
            tmp.delete()
        }
    }

    fun importUri(context: Context, uri: Uri, displayName: String): InstalledDriver {
        val safe = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tmp = File(AppPaths.cacheDir, "drivers/import_${System.currentTimeMillis()}_$safe")
        tmp.parentFile?.mkdirs()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { input.copyTo(it) }
            } ?: error("Não foi possível ler o arquivo selecionado.")
            return installFile(tmp, displayName)
        } finally {
            tmp.delete()
        }
    }

    private fun installFile(file: File, originalName: String): InstalledDriver {
        val baseName = originalName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "driver" }
        val dstDir = File(AppPaths.driversDir, baseName).apply {
            deleteRecursively()
            mkdirs()
        }
        if (originalName.endsWith(".so", ignoreCase = true)) {
            file.copyTo(File(dstDir, originalName), overwrite = true)
        } else {
            ZipInputStream(FileInputStream(file).buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val entryPath = e.name
                    val fileName = File(entryPath).name
                    if (entryPath.contains("__MACOSX/") || fileName.startsWith("._") || fileName.isBlank()) {
                        continue
                    }
                    val out = File(dstDir, fileName)
                    out.outputStream().use { z.copyTo(it) }
                }
            }
        }
        val parsed = parseDir(dstDir) ?: run {
            dstDir.deleteRecursively()
            error("Nenhuma biblioteca .so válida encontrada no pacote.")
        }
        if (!isValidArm64Elf(parsed.library)) {
            dstDir.deleteRecursively()
            error("Biblioteca ${parsed.library.name} não é um binário ELF ARM64 válido.")
        }
        return parsed
    }

    private fun parseDir(dir: File): InstalledDriver? {
        if (!dir.isDirectory) return null
        val metaFile = File(dir, "meta.json")
        var name = dir.name
        var desc = ""
        var ver = ""
        var author = ""
        var vendor = ""
        var libName = ""
        var minApi = 0
        if (metaFile.isFile) {
            runCatching {
                val j = JSONObject(metaFile.readText())
                name = j.optString("name", name).ifBlank { name }
                desc = j.optString("description", "")
                ver = j.optString("driverVersion", "")
                author = j.optString("author", "")
                vendor = j.optString("vendor", "")
                libName = j.optString("libraryName", "")
                minApi = j.optInt("minApi", 0)
            }
        }
        val lib = if (libName.isNotEmpty() && File(dir, libName).isFile) File(dir, libName)
        else dir.listFiles()?.firstOrNull { it.isFile && !it.name.startsWith(".") && it.name.endsWith(".so") }
        lib ?: return null
        val kind = kindOf(lib.name, "$name $desc $vendor $author")
        return InstalledDriver(dir, name, desc, ver, author, lib, kind, minApi)
    }
}
