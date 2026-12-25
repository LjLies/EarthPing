package io.github.ljlies.earthping.provider

/**
 * JMA numbers its early warnings, and every relay passes the number on. With the same ID from each
 * of them, a warning is one earthquake whichever relay is faster, and either one can revise or
 * cancel it.
 */
internal object JmaWarning {
    const val TYPE = "jma_eew"
    private const val PREFIX = "jma#$TYPE:"

    fun key(event: String) = PREFIX + event
    fun isKey(id: String) = id.startsWith(PREFIX)
}
