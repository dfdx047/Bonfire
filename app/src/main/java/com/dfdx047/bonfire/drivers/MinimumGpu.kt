package com.dfdx047.bonfire.drivers

/**
 * The minimum GPU of the README (Adreno 6xx, Mali-G57 / Valhall). Below it the games have only been seen failing
 * (issue #25: Mali-G52, black screen), so the launcher says it before starting instead of after.
 * An unknown name (PowerVR, Xclipse, empty) gives no warning: nothing was measured on them.
 */
object MinimumGpu {
    private val adreno = Regex("""Adreno.*?(\d{3})""", RegexOption.IGNORE_CASE)
    private val mali = Regex("""Mali-([TG])(\d{2,3})""", RegexOption.IGNORE_CASE)

    /** The Bifrost models; the later ones (G57, G68, G77, G78, G310, G510 and up) are Valhall or newer. */
    private val bifrost = setOf(31, 51, 52, 71, 72, 76)

    fun below(gpu: String): Boolean {
        mali.find(gpu)?.let { m ->
            return m.groupValues[1].equals("T", ignoreCase = true) || m.groupValues[2].toInt() in bifrost
        }
        return adreno.find(gpu)?.let { it.groupValues[1].toInt() < 600 } ?: false
    }
}
