package io.github.ljlies.earthping.provider

import org.json.JSONObject

/** Coverage of earthquake origins is not evidence that a destination receives warnings. */
internal enum class Scope { ORIGIN, DESTINATION, UNSPECIFIED }
internal enum class Indication { UNKNOWN, UNVERIFIED, CATALOGUE, FRINGE, OVERLAP, CLAIMED }

internal data class LayerId(val source: String, val product: Product, val scope: Scope)

/** Built-in inference and server claims stay distinct from confirmed service. */
internal class CoverageLayer(
    val id: LayerId,
    private val default: Indication = Indication.UNKNOWN,
    entries: Map<Int, Indication> = emptyMap(),
) {
    private val entries = entries.toMap()

    init {
        require(id.source.isNotBlank())
        require(default in setOf(Indication.UNKNOWN, Indication.UNVERIFIED, Indication.CATALOGUE))
        require(default != Indication.CATALOGUE || id.product == Product.RAPID_REPORT)
        require(this.entries.keys.all { it in 1..757 })
    }

    operator fun get(region: Int): Indication {
        require(region in 1..757)
        return entries[region] ?: default
    }
}

/** Read the optional resource for a trusted, bundled plugin. No remote lookup. */
internal fun bundledCoverage(providerId: String): List<CoverageLayer> {
    require(providerId.matches(Regex("[a-z0-9_-]+")))
    val stream = CoverageLayer::class.java.getResourceAsStream("/coverage/$providerId.json") ?: return emptyList()
    val json = JSONObject(stream.bufferedReader().use { it.readText() })
    require(json.get("version") == 1)
    val array = json.getJSONArray("layers")
    val layers = List(array.length()) { index ->
        val layer = array.getJSONObject(index)
        val id = LayerId(layer.getString("source"), Product.valueOf(layer.getString("product").uppercase()),
            Scope.valueOf(layer.getString("scope").uppercase()))
        val entries = mutableMapOf<Int, Indication>()
        for (kind in listOf(Indication.FRINGE, Indication.OVERLAP)) {
            val name = kind.name.lowercase()
            if (!layer.has(name)) continue
            val regions = layer.getJSONArray(name)
            repeat(regions.length()) { i ->
                val region = regions.get(i)
                require(region is Int && entries.put(region, kind) == null)
            }
        }
        CoverageLayer(id, Indication.valueOf(layer.getString("default").uppercase()), entries)
    }
    require(layers.distinctBy { it.id }.size == layers.size)
    return layers
}

/**
 * One cache per approved configured instance. A plugin publishes a complete replacement
 * for one upstream product and scope. Drop the cache when the instance is removed.
 * Revisions remain monotonic even after expiry so replay cannot resurrect old data.
 */
internal class InstanceCoverage(private val provider: Provider, private val instanceId: String) {
    private val bundled by lazy { bundledCoverage(provider.id).associateBy { it.id } }
    private data class Snapshot(val revision: Long, val expiresAtMs: Long, val layer: CoverageLayer)
    private val updates = mutableMapOf<LayerId, Snapshot>()

    @Synchronized
    fun publish(
        instance: String, version: Int, id: LayerId, revision: Long,
        expiresAtMs: Long, regions: List<Int>, nowMs: Long,
    ): Boolean {
        if (instance != instanceId || version != 1 || id.product !in provider.products ||
            id.source.isBlank() || revision < 0 || revision <= (updates[id]?.revision ?: -1L) ||
            expiresAtMs <= nowMs || regions.size > 757) return false
        val entries = mutableMapOf<Int, Indication>()
        for (region in regions) {
            if (region !in 1..757 || entries.put(region, Indication.CLAIMED) != null) return false
        }
        updates[id] = Snapshot(revision, expiresAtMs, CoverageLayer(id, entries = entries))
        return true
    }

    @Synchronized
    fun layers(nowMs: Long): Map<LayerId, CoverageLayer> {
        val result = bundled.toMutableMap()
        for ((id, update) in updates) {
            if (nowMs < update.expiresAtMs) result[id] = update.layer
        }
        return result
    }
}
