package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.optDoubleOrNull
import org.json.JSONObject

/**
 * Early warnings of Japan's and China's agencies, relayed by Wolfx (https://wolfx.jp/en/docs/open-api).
 * Its terms allow apps that connect directly and ask for a credit to Wolfx Project.
 */
object WolfxProvider : Provider {
    // Without the lists and the tsunami bulletin, which is repeated every minute.
    const val URL = "wss://ws-api.wolfx.jp/all_eew?exclude=cenc_eqlist,jma_eqlist,jma_tsunami,jma_special_eq"

    private class Issuer(val name: String, val utcOffset: Int)
    private const val JMA = JmaWarning.TYPE
    private val issuers = mapOf(
        JMA to Issuer("Japan Meteorological Agency", 9),
        "cenc_eew" to Issuer("China Earthquake Administration", 8),
        "sc_eew" to Issuer("Sichuan Earthquake Administration", 8),
        "fj_eew" to Issuer("Fujian Earthquake Administration", 8),
        "cq_eew" to Issuer("Chongqing Earthquake Administration", 8),
    )
    private val drill = Regex("訓練|訓练|训练|試験|试验|測試|测试|演練|演练")

    override val id = "wolfx"
    override val displayName = "Wolfx"
    override val endpoint = Endpoint.Fixed(URL)
    override val products = setOf(Product.EARLY_WARNING)
    override val delivery = mapOf(Transport.WEBSOCKET to SubscriptionShape.WholeStream)
    override val about = R.string.about_wolfx

    override fun parse(message: JSONObject, source: Source): FeedMessage? {
        val type = message.optString("type")
        val issuer = issuers[type] ?: return null
        // Event IDs are only unique within an issuer.
        val event = message.optString("EventID").ifEmpty { return null }
        val id = if (type == JMA) JmaWarning.key(event) else FeedParser.key(source, "$type:$event")
        val status = message.optJSONObject("Issue")?.optString("Status").orEmpty()
        if (message.optBoolean("isTraining") ||
            listOf("Title", "Hypocenter", "HypoCenter").any { drill in message.optString(it) } || drill in status) return null
        if (message.optBoolean("isCancel")) return FeedMessage.Cancel(id, null, "retracted", null)
        // Issued from shaking at a station or two: the position and magnitude are placeholders.
        if (message.optBoolean("isAssumption") || "最大予測震度のみ" in message.optString("CodeType")) return null
        fun time(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
            message.optString(key).ifEmpty { null }?.let { FeedParser.localTime(it, issuer.utcOffset) }
        }
        return FeedParser.quakeWithKey(source, id,
            lat = message.optDoubleOrNull("Latitude"), lon = message.optDoubleOrNull("Longitude"),
            magnitude = message.optDoubleOrNull("Magnitude") ?: message.optDoubleOrNull("Magunitude"),
            depthKm = message.optDoubleOrNull("Depth"),
            originMs = time("OriginTime"), updatedMs = time("AnnouncedTime", "ReportTime"),
            revision = (message.optDoubleOrNull("Serial") ?: message.optDoubleOrNull("ReportNum"))?.toInt(),
            confidence = if (type == JMA) confidence(message) else null,
            region = message.optString("Hypocenter").ifEmpty { message.optString("HypoCenter") })
    }

    /** JMA locates a forecast's first reports from a single station. Its public warnings need two. */
    private fun confidence(message: JSONObject): Int {
        val epicentre = message.optJSONObject("Accuracy")?.optString("Epicenter").orEmpty()
        return when {
            message.optBoolean("isWarn") -> 3
            Regex("[（(][1１] ?点|[PＰ] ?波|レベル").containsMatchIn(epicentre) -> 1
            else -> 2
        }
    }

    private fun issuer(alert: Alert) = alert.id.substringAfter('#').substringBefore(':')
    override fun agency(alert: Alert) = "$id/${issuer(alert)}"
    override fun credits(alert: Alert) =
        listOfNotNull(issuers[issuer(alert)]?.let { Credit(it.name) }, Credit("Wolfx Project", "https://wolfx.jp"))
}
