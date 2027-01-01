// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import androidx.appcompat.app.AppCompatDelegate
import com.dfdx047.bonfire.data.AchievementItem
import com.dfdx047.bonfire.data.Achievements
import com.dfdx047.bonfire.data.AchievementsCatalog
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.StationZCloudBridge
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Catalogo oficial dos 43 trofeus de Dark Souls III (PS4, CUSA07439/CUSA03388/CUSA03365) em
 * PT-BR / EN / ES, extrator de icones PNG nao-criptografados do trophy00.trp do dump do usuario
 * e persistencia de desbloqueios em user_data/ds3/achievements/CUSA07439.toml.
 */
object Ds3Trophies {
    private const val FILETIME_EPOCH_DIFF = 116444736000000000L
    private const val TRP_MAGIC = 0xDCA24D00.toInt()
    private val TROPHY_LINE_REGEX = Regex("""Runtime:\s+trophy\s+(\d+)\s+unlocked""")

    enum class Grade(val points: Int) {
        PLATINUM(300),
        GOLD(90),
        SILVER(30),
        BRONZE(15),
    }

    data class Spec(
        val id: Int,
        val grade: Grade,
        val secret: Boolean,
        val namePt: String,
        val descPt: String,
        val nameEn: String,
        val descEn: String,
        val nameEs: String,
        val descEs: String,
    ) {
        val imageId: Int get() = id + 1

        fun name(lang: String): String = when (lang) {
            "pt" -> namePt
            "es" -> nameEs
            else -> nameEn
        }

        fun desc(lang: String): String = when (lang) {
            "pt" -> descPt
            "es" -> descEs
            else -> descEn
        }
    }

    val ALL: List<Spec> = listOf(
        Spec(
            0, Grade.PLATINUM, false,
            "A Alma Sombria", "Adquira todos os troféus.",
            "The Dark Soul", "Acquire all trophies.",
            "El alma oscura", "Consigue todos los trofeos.",
        ),
        Spec(
            1, Grade.GOLD, true,
            "Acender a Primeira Chama", "Chegue ao final \"Acender a Primeira Chama\".",
            "To Link the First Flame", "Reach \"To Link the First Flame\" ending.",
            "Enlazar la Primera Llama", "Alcanza el final \"Enlazar la Primera Llama\".",
        ),
        Spec(
            2, Grade.GOLD, true,
            "O Fim do Fogo", "Chegue ao final \"O Fim do Fogo\".",
            "The End of Fire", "Reach \"The End of Fire\" ending.",
            "El fin del fuego", "Alcanza el final \"El fin del fuego\".",
        ),
        Spec(
            3, Grade.GOLD, true,
            "A Usurpação do Fogo", "Chegue ao final \"A Usurpação do Fogo\".",
            "The Usurpation of Fire", "Reach \"The Usurpation of Fire\" ending.",
            "La usurpación del fuego", "Alcanza el final \"La usurpación del fuego\".",
        ),
        Spec(
            4, Grade.SILVER, true,
            "Senhores das Cinzas: Vigilantes do Abismo", "Derrote os Vigilantes do Abismo, Senhores das Cinzas.",
            "Lords of Cinder: Abyss Watchers", "Defeat the Abyss Watchers, Lords of Cinder.",
            "Señores de la Ceniza: Vigilantes del Abismo", "Derrota a los Vigilantes del Abismo, Señores de la Ceniza.",
        ),
        Spec(
            5, Grade.SILVER, true,
            "Senhor das Cinzas: Yhorm, o Gigante", "Derrote Yhorm, o Gigante, Senhor das Cinzas.",
            "Lord of Cinder: Yhorm the Giant", "Defeat Yhorm the Giant, Lord of Cinder.",
            "Señor de la Ceniza: Yhorm, el Gigante", "Derrota a Yhorm, el Gigante, Señor de la Ceniza.",
        ),
        Spec(
            6, Grade.SILVER, true,
            "Senhor das Cinzas: Aldrich, Devorador de Deuses", "Derrote Aldrich, Devorador de Deuses, Senhor das Cinzas.",
            "Lord of Cinder: Aldritch, Devourer of Gods", "Defeat Aldritch, Devourer of Gods, Lord of Cinder.",
            "Señor de la Ceniza: Aldrich, Devorador de Dioses", "Derrota a Aldrich, Devorador de Dioses, Señor de la Ceniza.",
        ),
        Spec(
            7, Grade.SILVER, true,
            "Senhor das Cinzas: Lothric, Príncipe Mais Jovem", "Derrote Lothric, Príncipe Mais Jovem, Senhor das Cinzas.",
            "Lord of Cinder: Lothric, Younger Prince", "Defeat Lothric, Younger Prince, Lord of Cinder.",
            "Señor de la Ceniza: Lothric, el príncipe menor", "Derrota a Lothric, el príncipe menor, Señor de la Ceniza.",
        ),
        Spec(
            8, Grade.SILVER, false,
            "Reforço Supremo de Arma", "Reforce qualquer arma até o nível máximo.",
            "Supreme Weapon Reinforcement", "Reinforce any weapon to the highest level.",
            "Refuerzo de arma supremo", "Refuerza cualquier arma hasta el nivel máximo.",
        ),
        Spec(
            9, Grade.SILVER, false,
            "Mestre da Infusão", "Realize todas as formas de infusão.",
            "Master of Infusion", "Perform all forms of infusion.",
            "Maestro de la imbuición", "Realiza todos los tipos de imbuición.",
        ),
        Spec(
            10, Grade.SILVER, false,
            "Mestre dos Feitiços", "Adquira todos os feitiços.",
            "Master of Sorceries", "Acquire all sorceries.",
            "Maestro de la hechicería", "Consigue todos los hechizos.",
        ),
        Spec(
            11, Grade.SILVER, false,
            "Mestre das Piromancias", "Adquira todas as piromancias.",
            "Master of Pyromancies", "Acquire all pyromancies.",
            "Maestro de la piromancia", "Consigue todas las piromancias.",
        ),
        Spec(
            12, Grade.SILVER, false,
            "Mestre dos Milagres", "Adquira todos os milagres.",
            "Master of Miracles", "Acquire all miracles.",
            "Maestro de los milagros", "Consigue todos los milagros.",
        ),
        Spec(
            13, Grade.SILVER, false,
            "Mestre dos Anéis", "Adquira todos os anéis.",
            "Master of Rings", "Acquire all rings.",
            "Maestro de los anillos", "Consigue todos los anillos.",
        ),
        Spec(
            14, Grade.SILVER, false,
            "Mestre da Expressão", "Aprenda todos os gestos.",
            "Master of Expression", "Learn all gestures.",
            "Maestro de la expresión", "Aprende todos los gestos.",
        ),
        Spec(
            15, Grade.SILVER, false,
            "Fogueira Suprema", "Reforce uma fogueira até o nível máximo.",
            "Ultimate Bonfire", "Reinforce a bonfire to the highest level.",
            "Hoguera definitiva", "Refuerza una hoguera hasta el nivel máximo.",
        ),
        Spec(
            16, Grade.SILVER, false,
            "Estus Supremo", "Reforce o Frasco de Estus até o nível máximo.",
            "Ultimate Estus", "Reinforce the Estus Flask to the highest level.",
            "Estus definitivo", "Refuerza el frasco de Estus hasta el nivel máximo.",
        ),
        Spec(
            17, Grade.BRONZE, true,
            "Pacto: Guerreiro da Luz Solar", "Descubra o pacto Guerreiro da Luz Solar.",
            "Covenant: Warrior of Sunlight", "Discover Warrior of Sunlight covenant.",
            "Juramento: Guerrero de la Luz Solar", "Descubre el juramento Guerrero de la Luz Solar.",
        ),
        Spec(
            18, Grade.BRONZE, true,
            "Pacto: Caminho Azul", "Descubra o pacto Caminho Azul.",
            "Covenant: Way of Blue", "Discover Way of Blue covenant.",
            "Juramento: Senda Azul", "Descubre el juramento Senda Azul.",
        ),
        Spec(
            19, Grade.BRONZE, true,
            "Pacto: Sentinelas Azuis", "Descubra o pacto Sentinelas Azuis.",
            "Covenant: Blue Sentinels", "Discover Blue Sentinels covenant.",
            "Juramento: Centinelas Azules", "Descubre el juramento Centinelas Azules.",
        ),
        Spec(
            20, Grade.BRONZE, true,
            "Pacto: Lâmina da Lua Negra", "Descubra o pacto Lâmina da Lua Negra.",
            "Covenant: Blade of the Darkmoon", "Discover Blade of the Darkmoon covenant.",
            "Juramento: Espada de la Luna Oscura", "Descubre el juramento Espada de la Luna Oscura.",
        ),
        Spec(
            21, Grade.BRONZE, true,
            "Pacto: Dedos de Rosaria", "Descubra o pacto Dedos de Rosaria.",
            "Covenant: Rosaria's Fingers", "Discover Rosaria's Fingers covenant.",
            "Juramento: Dedos de Rosaria", "Descubre el juramento Dedos de Rosaria.",
        ),
        Spec(
            22, Grade.BRONZE, true,
            "Pacto: Criadores de Montes", "Descubra o pacto Criadores de Montes.",
            "Covenant: Mound-makers", "Discover Mound-makers covenant.",
            "Juramento: Apiladores", "Descubre el juramento Apiladores.",
        ),
        Spec(
            23, Grade.BRONZE, true,
            "Pacto: Cães de Guarda de Farron", "Descubra o pacto Cães de Guarda de Farron.",
            "Covenant: Watchdogs of Farron", "Discover Watchdogs of Farron covenant.",
            "Juramento: Sabuesos de Farron", "Descubre el juramento Sabuesos de Farron.",
        ),
        Spec(
            24, Grade.BRONZE, true,
            "Pacto: Fiéis de Aldrich", "Descubra o pacto Fiéis de Aldrich.",
            "Covenant: Aldrich Faithful", "Discover Aldrich Faithful covenant.",
            "Juramento: Fieles de Aldrich", "Descubre el juramento Fieles de Aldrich.",
        ),
        Spec(
            25, Grade.BRONZE, true,
            "Túmulos Abandonados", "Chegue aos Túmulos Abandonados.",
            "Untended Graves", "Reach the Untended Graves.",
            "Tumbas Olvidadas", "Llega a las Tumbas Olvidadas.",
        ),
        Spec(
            26, Grade.BRONZE, true,
            "Pico dos Arquidragões", "Chegue ao Pico dos Arquidragões.",
            "Archdragon Peak", "Reach Archdragon Peak.",
            "Pico del Archidragón", "Llega al Pico del Archidragón.",
        ),
        Spec(
            27, Grade.BRONZE, true,
            "Iudex Gundyr", "Derrote Iudex Gundyr.",
            "Iudex Gundyr", "Defeat Iudex Gundyr.",
            "Iudex Gundyr", "Derrota a Iudex Gundyr.",
        ),
        Spec(
            28, Grade.BRONZE, true,
            "Vordt do Vale Boreal", "Derrote Vordt do Vale Boreal.",
            "Vordt of the Boreal Valley", "Defeat Vordt of the Boreal Valley.",
            "Vordt del Valle Boreal", "Derrota a Vordt del Valle Boreal.",
        ),
        Spec(
            29, Grade.BRONZE, true,
            "Árvore Grande Apodrecida", "Derrote a Árvore Grande Apodrecida.",
            "Curse-rotted Greatwood", "Defeat the Curse-rotted Greatwood.",
            "Árbol gigante con maldición", "Derrota al Árbol gigante con maldición.",
        ),
        Spec(
            30, Grade.BRONZE, true,
            "Sábio de Cristal", "Derrote o Sábio de Cristal.",
            "Crystal Sage", "Defeat Crystal Sage.",
            "Sabio de cristal", "Derrota al Sabio de cristal.",
        ),
        Spec(
            31, Grade.BRONZE, true,
            "Diáconos das Profundezas", "Derrote os Diáconos das Profundezas.",
            "Deacons of the Deep", "Defeat the Deacons of the Deep.",
            "Diáconos de la Oscuridad", "Derrota a los Diáconos de la Oscuridad.",
        ),
        Spec(
            32, Grade.BRONZE, true,
            "Alto Lorde Wolnir", "Derrote o Alto Lorde Wolnir.",
            "High Lord Wolnir", "Defeat High Lord Wolnir.",
            "Gran Señor Wolnir", "Derrota al Gran Señor Wolnir.",
        ),
        Spec(
            33, Grade.BRONZE, true,
            "Pontífice Sulyvahn", "Derrote o Pontífice Sulyvahn.",
            "Pontiff Sulyvahn", "Defeat Pontiff Sulyvahn.",
            "Pontífice Sulyvahn", "Derrota al Pontífice Sulyvahn.",
        ),
        Spec(
            34, Grade.BRONZE, true,
            "Dançarina do Vale Boreal", "Derrote a Dançarina do Vale Boreal.",
            "Dancer of the Boreal Valley", "Defeat Dancer of the Boreal Valley.",
            "Bailarina del Valle Boreal", "Derrota a la Bailarina del Valle Boreal.",
        ),
        Spec(
            35, Grade.BRONZE, true,
            "Armadura do Matador de Dragões", "Derrote a Armadura do Matador de Dragões.",
            "Dragonslayer Armour", "Defeat Dragonslayer Armour.",
            "Armadura del Asesino de dragones", "Derrota a la Armadura del Asesino de dragones.",
        ),
        Spec(
            36, Grade.BRONZE, true,
            "Antigo Rei Demônio", "Derrote o Antigo Rei Demônio.",
            "Old Demon King", "Defeat Old Demon King.",
            "Viejo Rey Demonio", "Derrota al Viejo Rey Demonio.",
        ),
        Spec(
            37, Grade.BRONZE, true,
            "Oceiros, o Rei Consumido", "Derrote Oceiros, o Rei Consumido.",
            "Oceiros, the Consumed King", "Defeat Oceiros, the Consumed King.",
            "Oceiros, el Rey Consumido", "Derrota a Oceiros, el Rey Consumido.",
        ),
        Spec(
            38, Grade.BRONZE, true,
            "Campeão Gundyr", "Derrote o Campeão Gundyr.",
            "Champion Gundyr", "Defeat Champion Gundyr.",
            "Campeón Gundyr", "Derrota al Campeón Gundyr.",
        ),
        Spec(
            39, Grade.BRONZE, true,
            "Serpe Anciã", "Derrote a Serpe Anciã.",
            "Ancient Wyvern", "Defeat Ancient Wyvern.",
            "Wyvern antiguo", "Derrota al Wyvern antiguo.",
        ),
        Spec(
            40, Grade.BRONZE, true,
            "O Rei Sem Nome", "Derrote o Rei Sem Nome.",
            "The Nameless King", "Defeat Nameless King.",
            "El Rey Sin Nombre", "Derrota al Rey Sin Nombre.",
        ),
        Spec(
            41, Grade.BRONZE, false,
            "Acender", "Acenda uma fogueira pela primeira vez.",
            "Enkindle", "Light a bonfire flame for the first time.",
            "Avivar", "Enciende una hoguera por primera vez.",
        ),
        Spec(
            42, Grade.BRONZE, false,
            "Abraçar a Chama", "Torne-se um Hospedeiro de Brasas pela primeira vez.",
            "Embrace the Flame", "Become a Host of Embers for the first time.",
            "Abrazar la llama", "Conviértete en Anfitrión de las Ascuas por primera vez.",
        ),
    )

    private val byId: Map<Int, Spec> = ALL.associateBy { it.id }

    fun spec(id: Int): Spec? = byId[id]

    fun currentLang(): String {
        val tag = AppCompatDelegate.getApplicationLocales()[0]?.language ?: Locale.getDefault().language
        return when (tag.lowercase(Locale.ROOT)) {
            "pt" -> "pt"
            "es" -> "es"
            else -> "en"
        }
    }

    fun unlocksFile(): File = File(AppPaths.userDataDir(SoulsGame.DS3), "achievements/${SoulsGame.DS3.titleIdHex}.toml")

    private fun nowFiletime(): Long = System.currentTimeMillis() * 10_000L + FILETIME_EPOCH_DIFF

    fun loadUnlocks(): MutableMap<Int, Long> {
        val out = LinkedHashMap<Int, Long>()
        val candidates = listOf(
            unlocksFile(),
            File(AppPaths.appDir, "${SoulsGame.DS3.id}/achievements/${SoulsGame.DS3.titleIdHex}.toml"),
        )
        for (f in candidates) {
            if (!f.isFile) continue
            val map = runCatching { StationZCloudBridge.parseUnlockTomlText(f.readText(Charsets.UTF_8)) }.getOrDefault(emptyMap())
            for ((id, ts) in map) {
                val prev = out[id]
                if (prev == null || (ts > 0L && (prev == 0L || ts < prev))) out[id] = ts
            }
        }
        return out
    }

    private fun saveUnlocks(unlocks: Map<Int, Long>) {
        val dst = unlocksFile()
        dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        val text = StationZCloudBridge.formatUnlockToml(unlocks)
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(dst)) {
            dst.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** Extrai IDs de trofeus de linhas `Runtime: trophy <id> unlocked` do log do runtime DS3. */
    fun parseUnlockedIdsFromText(text: String): List<Int> =
        TROPHY_LINE_REGEX.findAll(text)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in byId }
            .distinct()
            .toList()

    /**
     * Registra o desbloqueio de um trofeu do DS3 em disco (e o trofeu Platina ID 0 caso 1..42
     * tenham sido todos obtidos). Retorna apenas os trofeus recem-desbloqueados (para exibir toast).
     */
    @Synchronized
    fun recordUnlock(trophyId: Int, filetime: Long = nowFiletime()): List<AchievementItem> {
        val spec = byId[trophyId] ?: return emptyList()
        val unlocks = loadUnlocks()
        val newlyUnlocked = ArrayList<Spec>(2)
        if (!unlocks.containsKey(spec.id)) {
            unlocks[spec.id] = filetime
            newlyUnlocked += spec
        }
        // Concede a Platina (ID 0) automaticamente quando todos os 42 demais trofeus forem obtidos
        if (spec.id != 0 && !unlocks.containsKey(0) && (1..42).all { unlocks.containsKey(it) }) {
            unlocks[0] = filetime
            byId[0]?.let { newlyUnlocked += it }
        }
        if (newlyUnlocked.isNotEmpty()) {
            runCatching { saveUnlocks(unlocks) }.onFailure {
                AppLog.w("ds3", "Falha ao gravar trofeu DS3 #$trophyId: ${it.message}")
            }
            AppLog.i("ds3", "Trofeu DS3 desbloqueado: ${newlyUnlocked.joinToString { "#${it.id} ${it.nameEn}" }}")
        }
        val lang = currentLang()
        return newlyUnlocked.map { s -> toItem(s, unlocked = true, unlockedAt = filetime, lang = lang) }
    }

    /** Importa retroativamente trofeus gravados em logs recentes do DS3 ainda nao persistidos no TOML. */
    fun syncFromLogs() {
        val logs = listOf(
            AppPaths.lastRunLog(SoulsGame.DS3),
            File(AppPaths.logsDir, "android-game.prev.log"),
        )
        val existing = loadUnlocks()
        var changed = false
        for (log in logs) {
            if (!log.isFile || log.length() <= 0L) continue
            val ts = log.lastModified().takeIf { it > 0L }?.let { it * 10_000L + FILETIME_EPOCH_DIFF } ?: nowFiletime()
            runCatching {
                log.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        if (line.contains("Runtime: trophy ")) {
                            for (id in parseUnlockedIdsFromText(line)) {
                                if (!existing.containsKey(id)) {
                                    existing[id] = ts
                                    changed = true
                                }
                            }
                        }
                    }
                }
            }
        }
        if (changed) {
            if (!existing.containsKey(0) && (1..42).all { existing.containsKey(it) }) {
                existing[0] = nowFiletime()
            }
            runCatching { saveUnlocks(existing) }
        }
    }

    /**
     * Extrai os icones PNG nao-criptografados (flag == 0: TROP000.PNG..TROP042.PNG) do arquivo
     * sce_sys/trophy/trophy00.trp do dump do usuario para cache/ach_icons/ds3/<id+1>.png.
     */
    fun ensureIconsExtracted(gameDirPath: String) {
        if (gameDirPath.isBlank()) return
        val trp = File(gameDirPath, "sce_sys/trophy/trophy00.trp")
        if (!trp.isFile || trp.length() < 96L) return
        val outDir = Achievements.iconDir(SoulsGame.DS3).apply { mkdirs() }
        // Ja extraido se TROP000 (1.png) e TROP042 (43.png) existem
        if (File(outDir, "1.png").isFile && File(outDir, "43.png").isFile) return
        runCatching { extractTrpIcons(trp, outDir) }
            .onFailure { AppLog.w("ds3", "Extracao de icones trophy00.trp: ${it.message}") }
    }

    internal fun extractTrpIcons(trp: File, outDir: File): Int {
        var extracted = 0
        RandomAccessFile(trp, "r").use { f ->
            val hdr = ByteArray(64)
            f.readFully(hdr)
            val hb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
            val magic = hb.getInt(0)
            if (magic != TRP_MAGIC) return 0
            val ver = hb.getInt(4)
            val count = hb.getInt(16)
            val entrySize = hb.getInt(20)
            if (count <= 0 || count > 512 || entrySize < 52 || entrySize > 256) return 0
            val tableOff = if (ver >= 3) 0x60L else 0x40L
            val entryBuf = ByteArray(entrySize)
            val nameRegex = Regex("""^TROP(\d{3})\.PNG$""", RegexOption.IGNORE_CASE)
            for (i in 0 until count) {
                f.seek(tableOff + i.toLong() * entrySize)
                f.readFully(entryBuf)
                var nul = 0
                while (nul < 32 && entryBuf[nul] != 0.toByte()) nul++
                val name = String(entryBuf, 0, nul, Charsets.US_ASCII)
                val match = nameRegex.matchEntire(name) ?: continue
                val trophyId = match.groupValues[1].toIntOrNull() ?: continue
                val eb = ByteBuffer.wrap(entryBuf).order(ByteOrder.BIG_ENDIAN)
                val dataOff = eb.getLong(32)
                val dataSize = eb.getLong(40)
                val flag = eb.getInt(48)
                // flag == 0 indica entrada sem criptografia (PNGs oficiais no TRP v3)
                if (flag != 0 || dataOff <= 0L || dataSize <= 8L || dataSize > 2L * 1024L * 1024L) continue
                if (dataOff + dataSize > f.length()) continue
                val png = ByteArray(dataSize.toInt())
                f.seek(dataOff)
                f.readFully(png)
                // Confere assinatura PNG (\x89PNG)
                if (png[0] != 0x89.toByte() || png[1] != 'P'.code.toByte() || png[2] != 'N'.code.toByte() || png[3] != 'G'.code.toByte()) {
                    continue
                }
                val dst = File(outDir, "${trophyId + 1}.png")
                dst.writeBytes(png)
                extracted++
            }
        }
        return extracted
    }

    fun loadCatalog(): AchievementsCatalog {
        val cfg = Ds3Config.load()
        val gameOk = Ds3Runtime.checkGame(cfg.gameDir).ok
        if (gameOk) {
            ensureIconsExtracted(cfg.gameDir)
        }
        syncFromLogs()
        val unlocks = loadUnlocks()
        val lang = currentLang()
        val items = ALL.map { spec ->
            val u = unlocks[spec.id]
            toItem(spec, unlocked = u != null, unlockedAt = u ?: 0L, lang = lang)
        }
        // Mostra catalogo completo se o dump foi configurado ou se ja ha algum trofeu desbloqueado
        return AchievementsCatalog(
            game = SoulsGame.DS3,
            items = items,
            gameImported = gameOk || unlocks.isNotEmpty(),
        )
    }

    private fun toItem(spec: Spec, unlocked: Boolean, unlockedAt: Long, lang: String): AchievementItem =
        AchievementItem(
            id = spec.id,
            imageId = spec.imageId,
            label = spec.name(lang),
            description = spec.desc(lang),
            unachieved = spec.desc(lang),
            gamerscore = spec.grade.points,
            secret = spec.secret,
            unlocked = unlocked,
            unlockedAt = unlockedAt,
            iconFile = Achievements.iconFileFor(SoulsGame.DS3, spec.imageId),
        )
}
